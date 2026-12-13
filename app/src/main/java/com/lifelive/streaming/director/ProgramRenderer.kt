package com.lifelive.streaming.director

import android.graphics.Matrix
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import org.webrtc.EglBase
import org.webrtc.GlRectDrawer
import org.webrtc.GlTextureFrameBuffer
import org.webrtc.VideoFrame
import org.webrtc.VideoFrameDrawer
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The "program bus" of the switcher.
 *
 * - It listens to exactly one camera [FrameBus] at a time ([select]). Switching camera is
 *   just moving this sink from one bus to another, which is instant.
 * - Every incoming frame is forwarded to [monitor] (the big PROGRAM preview on screen).
 * - While the stream is live, each new frame is drawn into an off-screen texture (FBO),
 *   scaled to the output size, and passed straight on to the video encoder. Passing frames
 *   through as they arrive keeps motion smooth (a second fixed clock beating against the
 *   camera's own clock made the output judder: some frames shown twice, others dropped).
 * - If a camera hiccups, or during a switch, a hold timer keeps re-sending the last good
 *   picture at the output frame rate, so the encoder never starves and the stream never breaks.
 */
class ProgramRenderer(private val rootEgl: EglBase) : VideoSink {

    val monitor = FrameBus()

    private val busLock = Any()
    private var bus: FrameBus? = null

    @Volatile
    var fill: Boolean = true

    // --- render thread state (only touched on [handler]'s thread) ---
    private var thread: HandlerThread? = null
    @Volatile
    private var handler: Handler? = null
    private var egl: EglBase? = null
    private var fbo: GlTextureFrameBuffer? = null
    private var drawer: GlRectDrawer? = null
    private var frameDrawer: VideoFrameDrawer? = null
    private var outW = 0
    private var outH = 0
    private var frameIntervalMs = 33L
    private var minIntervalMs = 25L
    private var lastPushAt = 0L
    private var deferredScheduled = false
    private val drawMatrix = Matrix()

    @Volatile
    private var running = false

    private val pendingLock = Any()
    private var pending: VideoFrame? = null

    /** Route the program output to another camera bus. Takes effect on the next frame. */
    fun select(target: FrameBus) {
        synchronized(busLock) {
            if (bus === target) return
            bus?.remove(this)
            bus = target
            target.add(this)
        }
    }

    override fun onFrame(frame: VideoFrame) {
        monitor.onFrame(frame)
        val h = handler
        if (!running || h == null) return
        frame.retain()
        val schedule: Boolean
        synchronized(pendingLock) {
            val old = pending
            pending = frame
            schedule = old == null
            old?.release()
        }
        if (schedule) {
            if (!h.post { drawPending() }) {
                synchronized(pendingLock) {
                    pending?.release()
                    pending = null
                }
            }
        }
    }

    /**
     * Start feeding the encoder's input [surface] at [fps]. Blocks until the GL context is
     * ready (max 3 s). Returns false if the GL setup failed.
     */
    fun attachOutput(surface: Surface, width: Int, height: Int, fps: Int): Boolean {
        detachOutput()
        val ht = HandlerThread("ProgramRender").apply { start() }
        val h = Handler(ht.looper)
        thread = ht
        val ready = CountDownLatch(1)
        var ok = false
        h.post {
            try {
                val e = EglBase.create(rootEgl.eglBaseContext, EglBase.CONFIG_RECORDABLE)
                e.createSurface(surface)
                e.makeCurrent()
                egl = e
                outW = width
                outH = height
                frameIntervalMs = (1000L / fps.coerceIn(1, 60)).coerceAtLeast(1)
                // Never feed the encoder much faster than the output rate (a frame that comes
                // early is sent a few ms later instead of being dropped).
                minIntervalMs = (frameIntervalMs * 9 / 10).coerceAtLeast(1)
                lastPushAt = 0L
                deferredScheduled = false
                drawer = GlRectDrawer()
                frameDrawer = VideoFrameDrawer()
                fbo = GlTextureFrameBuffer(GLES20.GL_RGBA).apply { setSize(width, height) }
                clearFbo()
                ok = true
            } catch (t: Throwable) {
                Log.e(TAG, "GL setup failed", t)
                releaseGl()
            }
            ready.countDown()
        }
        ready.await(3, TimeUnit.SECONDS)
        if (!ok) {
            ht.quitSafely()
            thread = null
            return false
        }
        handler = h
        running = true
        // Start the hold clock right away so the encoder gets (black) frames even before a camera is on air.
        h.post { push(frameIntervalMs) }
        return true
    }

    /** Stop feeding the encoder. Safe to call more than once. */
    fun detachOutput() {
        running = false
        val h = handler
        val ht = thread
        handler = null
        thread = null
        if (h != null && ht != null) {
            val done = CountDownLatch(1)
            h.removeCallbacksAndMessages(null)
            h.post {
                releaseGl()
                done.countDown()
            }
            done.await(2, TimeUnit.SECONDS)
            ht.quitSafely()
        }
        synchronized(pendingLock) {
            pending?.release()
            pending = null
        }
    }

    /** Re-sends the last picture when no fresh camera frame arrived in time. */
    private val hold = Runnable { if (running) push(frameIntervalMs) }

    /** Sends a fresh frame that arrived too soon after the previous one. */
    private val deferred = Runnable {
        deferredScheduled = false
        if (running) push(holdDelayMs())
    }

    private fun holdDelayMs(): Long = frameIntervalMs + frameIntervalMs / 2

    /** A new camera frame is in the FBO: send it now, or as soon as the rate cap allows. */
    private fun onFreshFrame() {
        val h = handler ?: return
        val now = SystemClock.uptimeMillis()
        if (now - lastPushAt >= minIntervalMs) {
            push(holdDelayMs())
        } else if (!deferredScheduled) {
            deferredScheduled = true
            h.postAtTime(deferred, lastPushAt + minIntervalMs)
        }
    }

    /** Push the FBO to the encoder, then re-arm the hold timer for [nextHoldMs]. */
    private fun push(nextHoldMs: Long) {
        val h = handler ?: return
        if (!running) return
        pushToEncoder()
        lastPushAt = SystemClock.uptimeMillis()
        h.removeCallbacks(deferred)
        deferredScheduled = false
        h.removeCallbacks(hold)
        h.postAtTime(hold, lastPushAt + nextHoldMs)
    }

    private fun drawPending() {
        val frame: VideoFrame
        synchronized(pendingLock) {
            frame = pending ?: return
            pending = null
        }
        var drawn = false
        try {
            val f = fbo
            val fd = frameDrawer
            val d = drawer
            if (running && f != null && fd != null && d != null) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f.frameBufferId)
                GLES20.glViewport(0, 0, outW, outH)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                val fw = frame.rotatedWidth.toFloat()
                val fh = frame.rotatedHeight.toFloat()
                if (fw > 0 && fh > 0) {
                    if (fill) {
                        // Center-crop: scale texture coordinates so the picture covers the frame.
                        val frameAspect = fw / fh
                        val outAspect = outW.toFloat() / outH
                        val sx: Float
                        val sy: Float
                        if (frameAspect > outAspect) {
                            sx = outAspect / frameAspect; sy = 1f
                        } else {
                            sx = 1f; sy = frameAspect / outAspect
                        }
                        drawMatrix.reset()
                        drawMatrix.preTranslate(0.5f, 0.5f)
                        drawMatrix.preScale(sx, sy)
                        drawMatrix.preTranslate(-0.5f, -0.5f)
                        fd.drawFrame(frame, d, drawMatrix, 0, 0, outW, outH)
                    } else {
                        // Letterbox: keep the whole picture visible with black bars.
                        val scale = minOf(outW / fw, outH / fh)
                        val dw = (fw * scale).toInt().coerceAtLeast(1)
                        val dh = (fh * scale).toInt().coerceAtLeast(1)
                        fd.drawFrame(frame, d, null, (outW - dw) / 2, (outH - dh) / 2, dw, dh)
                    }
                }
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                drawn = true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "drawPending failed", t)
        } finally {
            frame.release()
        }
        if (drawn) onFreshFrame()
    }

    private fun pushToEncoder() {
        val e = egl ?: return
        val f = fbo ?: return
        val d = drawer ?: return
        try {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, outW, outH)
            d.drawRgb(f.textureId, IDENTITY, outW, outH, 0, 0, outW, outH)
            e.swapBuffers(System.nanoTime())
        } catch (t: Throwable) {
            Log.w(TAG, "pushToEncoder failed", t)
        }
    }

    private fun clearFbo() {
        val f = fbo ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f.frameBufferId)
        GLES20.glViewport(0, 0, outW, outH)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun releaseGl() {
        try { fbo?.release() } catch (_: Throwable) {}
        try { drawer?.release() } catch (_: Throwable) {}
        try { frameDrawer?.release() } catch (_: Throwable) {}
        try {
            egl?.releaseSurface()
            egl?.release()
        } catch (_: Throwable) {}
        fbo = null
        drawer = null
        frameDrawer = null
        egl = null
    }

    companion object {
        private const val TAG = "ProgramRenderer"
        private val IDENTITY = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }
}
