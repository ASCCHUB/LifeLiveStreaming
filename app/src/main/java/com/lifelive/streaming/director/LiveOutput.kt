package com.lifelive.streaming.director

import android.media.AudioDeviceInfo
import android.media.MediaCodec
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.pedro.common.ConnectChecker
import com.pedro.rtmp.rtmp.RtmpClient
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

data class OutputConfig(
    val url: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val videoBitrate: Int,
    val audioSource: Int,
    val noiseSuppression: Boolean,
    val audioDelayMs: Int = 0,
)

/**
 * One continuous RTMP(S) broadcast:
 *   ProgramRenderer (GPU) -> H.264 encoder ┐
 *   Microphone            -> AAC encoder   ┴-> RtmpClient -> Facebook Live
 *
 * Camera switching happens upstream in [ProgramRenderer], so this object never restarts
 * while the broadcast is running. Network drops are retried automatically.
 */
class LiveOutput(
    private val renderer: ProgramRenderer,
    private val listener: Listener,
) : ConnectChecker, EncodedSink {

    interface Listener {
        fun onConnecting()
        fun onLive()
        fun onReconnecting(reason: String)
        fun onFailed(reason: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val rtmp = RtmpClient(this)
    private var video: VideoEncoder? = null
    private var audio: AudioEncoder? = null
    private var config: OutputConfig? = null
    private val connectRequested = AtomicBoolean(false)

    @Volatile
    private var stopped = false

    var targetBitrate = 0
        private set
    var currentBitrate = 0
        private set

    val audioLevel: Float get() = audio?.level ?: 0f

    fun start(cfg: OutputConfig, preferredInput: AudioDeviceInfo?, muted: Boolean): Boolean {
        config = cfg
        stopped = false
        targetBitrate = cfg.videoBitrate
        currentBitrate = cfg.videoBitrate
        val baseUs = System.nanoTime() / 1000
        try {
            rtmp.setReTries(RETRIES)
            rtmp.setVideoResolution(cfg.width, cfg.height)
            rtmp.setFps(cfg.fps)
            rtmp.setAudioInfo(AudioEncoder.SAMPLE_RATE, true)
            // Upload queue of about MAX_QUEUE_SECONDS. A bigger queue only adds delay on Facebook
            // when the internet slows down (the stream falls further and further behind).
            try { rtmp.resizeCache((cfg.fps + AUDIO_PACKETS_PER_SECOND) * MAX_QUEUE_SECONDS) } catch (_: Throwable) {}
            waitForKeyframe = false

            val v = VideoEncoder(cfg.width, cfg.height, cfg.fps, cfg.videoBitrate, baseUs, this)
            v.start()
            video = v
            // On a hard cut, start the new camera with a fresh full picture so it looks sharp at once.
            renderer.onCutFrame = { v.requestKeyframe() }
            if (!renderer.attachOutput(v.inputSurface, cfg.width, cfg.height, cfg.fps)) {
                throw IllegalStateException("Could not start the video renderer")
            }
            val a = AudioEncoder(cfg.audioSource, cfg.noiseSuppression, baseUs, this)
            a.muted = muted
            a.delayMs = cfg.audioDelayMs
            a.start(preferredInput)
            audio = a
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            release()
            return false
        }
        listener.onConnecting()
        // Connect as soon as the encoder produced SPS/PPS (normally < 200 ms); safety net 2 s.
        main.postDelayed({ connectOnce() }, 2000)
        return true
    }

    private fun connectOnce() {
        if (stopped) return
        if (connectRequested.compareAndSet(false, true)) {
            rtmp.connect(config?.url)
        }
    }

    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        try { rtmp.disconnect() } catch (_: Throwable) {}
        release()
    }

    private fun release() {
        renderer.detachOutput()
        renderer.onCutFrame = null
        try { video?.stop() } catch (_: Throwable) {}
        try { audio?.stop() } catch (_: Throwable) {}
        video = null
        audio = null
    }

    fun setMuted(muted: Boolean) {
        audio?.muted = muted
    }

    /** Changes the sound delay while live (takes effect within a fraction of a second). */
    fun setAudioDelay(ms: Int) {
        config = config?.copy(audioDelayMs = ms)
        audio?.delayMs = ms
    }

    fun setPreferredInput(device: AudioDeviceInfo?) {
        audio?.setPreferredDevice(device)
    }

    /** Bytes sent so far (for the upload-speed indicator). */
    fun bytesSent(): Long = try { rtmp.bytesSend } catch (_: Throwable) { 0L }

    @Volatile
    private var waitForKeyframe = false

    /**
     * Keeps the delay to Facebook short, the way OBS does: when more than about half the upload
     * queue (around 1.5 s) is waiting, drop what is queued and carry on from a fresh keyframe.
     * Viewers see a short skip instead of the stream drifting seconds behind. Returns true if it
     * had to drop.
     */
    fun trimBacklog(): Boolean {
        val backed = try { rtmp.hasCongestion(50f) } catch (_: Throwable) { false }
        if (!backed) return false
        waitForKeyframe = true
        try { rtmp.clearCache() } catch (_: Throwable) {}
        video?.requestKeyframe()
        Log.w(TAG, "upload queue too long: dropped it and restarted from a keyframe")
        return true
    }

    fun hasCongestion(): Boolean = try { rtmp.hasCongestion(20f) } catch (_: Throwable) { false }

    fun droppedVideoFrames(): Long = try { rtmp.droppedVideoFrames } catch (_: Throwable) { 0L }

    /** Simple adaptive bitrate: back off on congestion, recover slowly when the link is clean. */
    fun adaptBitrate(congested: Boolean) {
        val v = video ?: return
        val min = (targetBitrate * 0.35f).toInt()
        val next = if (congested) {
            (currentBitrate * 0.8f).toInt().coerceAtLeast(min)
        } else {
            (currentBitrate * 1.05f).toInt().coerceAtMost(targetBitrate)
        }
        if (next != currentBitrate) {
            currentBitrate = next
            v.setBitrate(next)
        }
    }

    // ---- EncodedSink ----

    override fun onVideoConfig(sps: ByteBuffer, pps: ByteBuffer) {
        rtmp.setVideoInfo(sps, pps, null)
        main.post { connectOnce() }
    }

    override fun onVideoPacket(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (!rtmp.isStreaming) return
        if (waitForKeyframe) {
            // After a drop, frames that depend on dropped ones would show as smears: skip them.
            if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0) return
            waitForKeyframe = false
        }
        rtmp.sendVideo(buffer, info)
    }

    override fun onAudioPacket(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (rtmp.isStreaming) rtmp.sendAudio(buffer, info)
    }

    // ---- ConnectChecker (called on the main thread) ----

    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() {
        if (stopped) return
        video?.requestKeyframe()
        listener.onLive()
    }

    override fun onConnectionFailed(reason: String) {
        if (stopped) return
        Log.w(TAG, "connection failed: $reason")
        if (rtmp.shouldRetry(reason)) {
            listener.onReconnecting(reason)
            rtmp.reConnect(RETRY_DELAY_MS)
        } else {
            listener.onFailed(reason)
        }
    }

    override fun onDisconnect() {}

    override fun onAuthError() {
        if (!stopped) listener.onFailed("Stream key rejected")
    }

    override fun onAuthSuccess() {}

    companion object {
        private const val TAG = "LiveOutput"
        private const val RETRIES = 1000
        private const val RETRY_DELAY_MS = 3000L
        private const val AUDIO_PACKETS_PER_SECOND = 47 // 48 kHz AAC, 1024 samples each
        private const val MAX_QUEUE_SECONDS = 3
    }
}
