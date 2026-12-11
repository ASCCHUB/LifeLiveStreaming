package com.lifelive.streaming.director

import android.os.SystemClock
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CopyOnWriteArraySet

/**
 * One FrameBus exists per camera slot and lives for the whole session.
 *
 * Incoming WebRTC video tracks come and go (a phone reconnects, flips camera, ...),
 * but everything downstream (preview monitors, the program renderer) only ever talks
 * to the bus. That is what makes switching and reconnects seamless: nothing has to be
 * re-wired on the output side when a camera drops and comes back.
 */
class FrameBus : VideoSink {
    private val sinks = CopyOnWriteArraySet<VideoSink>()

    @Volatile
    var lastFrameAt: Long = 0L
        private set

    @Volatile
    var frameWidth: Int = 0
        private set

    @Volatile
    var frameHeight: Int = 0
        private set

    override fun onFrame(frame: VideoFrame) {
        lastFrameAt = SystemClock.elapsedRealtime()
        frameWidth = frame.rotatedWidth
        frameHeight = frame.rotatedHeight
        for (sink in sinks) {
            try {
                sink.onFrame(frame)
            } catch (_: Throwable) {
                // A broken preview must never take down the program output.
            }
        }
    }

    fun add(sink: VideoSink) {
        sinks.add(sink)
    }

    fun remove(sink: VideoSink) {
        sinks.remove(sink)
    }

    /** True when frames arrived during the last [windowMs] milliseconds. */
    fun hasSignal(windowMs: Long = 1500): Boolean =
        lastFrameAt != 0L && SystemClock.elapsedRealtime() - lastFrameAt < windowMs
}
