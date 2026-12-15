package com.lifelive.streaming.director

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer

/** Callback used by both encoders to hand finished packets to the RTMP client. */
interface EncodedSink {
    fun onVideoConfig(sps: ByteBuffer, pps: ByteBuffer)
    fun onVideoPacket(buffer: ByteBuffer, info: MediaCodec.BufferInfo)
    fun onAudioPacket(buffer: ByteBuffer, info: MediaCodec.BufferInfo)
}

/**
 * Hardware H.264 encoder fed through an input Surface (zero-copy from the GPU).
 */
class VideoEncoder(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private var bitrate: Int,
    private val baseTimeUs: Long,
    private val sink: EncodedSink,
) {
    private lateinit var codec: MediaCodec
    lateinit var inputSurface: Surface
        private set

    @Volatile
    private var running = false
    private var drainThread: Thread? = null

    fun start() {
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        codec = MediaCodec.createEncoderByType(mime)
        // Try CBR + High profile + low latency first (what OBS sends to Facebook), then fall back
        // step by step to safe defaults for encoders that reject a setting.
        val attempts = listOf(
            buildFormat(cbr = true, high = true, realtime = true, lowLatency = true),
            buildFormat(cbr = true, high = true, realtime = true, lowLatency = false),
            buildFormat(cbr = true, high = false, realtime = true, lowLatency = false),
            buildFormat(cbr = false, high = false, realtime = false, lowLatency = false),
        )
        var configured = false
        for (format in attempts) {
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                configured = true
                break
            } catch (t: Throwable) {
                Log.w(TAG, "Encoder config rejected, trying fallback: ${t.message}")
                codec.reset()
            }
        }
        if (!configured) throw IllegalStateException("No H.264 encoder configuration accepted")
        inputSurface = codec.createInputSurface()
        codec.start()
        running = true
        drainThread = Thread({ drainLoop() }, "VideoEncoderDrain").apply { start() }
    }

    private fun buildFormat(cbr: Boolean, high: Boolean, realtime: Boolean, lowLatency: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2) // Facebook wants a keyframe every 2 s
            if (cbr) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            }
            if (high) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                // 1080p60 needs level 4.2; everything else fits in 4.1.
                val level = if (fps > 30 && width * height > 1280 * 720) {
                    MediaCodecInfo.CodecProfileLevel.AVCLevel42
                } else {
                    MediaCodecInfo.CodecProfileLevel.AVCLevel41
                }
                setInteger(MediaFormat.KEY_LEVEL, level)
            }
            if (realtime) {
                // Ask the hardware encoder to treat this as real-time work (lower latency, no frame queueing).
                setInteger(MediaFormat.KEY_PRIORITY, 0)
            }
            if (lowLatency) {
                // No B-frames and no frame look-ahead: each frame leaves the encoder as soon as it
                // is coded, like OBS's x264 "zerolatency" defaults for streaming.
                if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
            }
        }

    private fun drainLoop() {
        val info = MediaCodec.BufferInfo()
        while (running) {
            val index = try {
                codec.dequeueOutputBuffer(info, 10_000)
            } catch (t: Throwable) {
                if (running) Log.e(TAG, "dequeue failed", t)
                break
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = codec.outputFormat
                    val sps = format.getByteBuffer("csd-0")
                    val pps = format.getByteBuffer("csd-1")
                    if (sps != null && pps != null) sink.onVideoConfig(sps.duplicate(), pps.duplicate())
                }
                index >= 0 -> {
                    try {
                        val buffer = codec.getOutputBuffer(index)
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (buffer != null && info.size > 0 && !isConfig) {
                            enforceKeyframeInterval(info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                            info.presentationTimeUs = (info.presentationTimeUs - baseTimeUs).coerceAtLeast(0)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            sink.onVideoPacket(buffer, info)
                        }
                    } finally {
                        try { codec.releaseOutputBuffer(index, false) } catch (_: Throwable) {}
                    }
                }
            }
        }
    }

    fun setBitrate(newBitrate: Int) {
        bitrate = newBitrate
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, newBitrate) })
        } catch (_: Throwable) {}
    }

    private var lastKeyframeAtMs = 0L
    private var lastKeyRequestAtMs = 0L

    /**
     * Many phone encoders stretch the keyframe gap well past the 2 s that was asked for. Facebook
     * cuts the stream into pieces at keyframes, so a long gap means viewers see everything later.
     * Like OBS, make sure there is a keyframe at least every 2 seconds.
     */
    private fun enforceKeyframeInterval(isKeyframe: Boolean) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (isKeyframe || lastKeyframeAtMs == 0L) {
            lastKeyframeAtMs = now
            return
        }
        if (now - lastKeyframeAtMs >= KEYFRAME_INTERVAL_MS && now - lastKeyRequestAtMs >= 500) {
            lastKeyRequestAtMs = now
            requestKeyframe()
        }
    }

    fun requestKeyframe() {
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (_: Throwable) {}
    }

    fun stop() {
        running = false
        try { drainThread?.join(500) } catch (_: Throwable) {}
        try { codec.stop() } catch (_: Throwable) {}
        try { codec.release() } catch (_: Throwable) {}
        try { inputSurface.release() } catch (_: Throwable) {}
    }

    companion object {
        private const val TAG = "VideoEncoder"
        private const val KEYFRAME_INTERVAL_MS = 2000L
    }
}

/**
 * Microphone -> AAC-LC 48 kHz stereo. The microphone keeps running for the whole broadcast
 * and is completely independent of the video switching, so the audio never drops when
 * the camera changes.
 */
class AudioEncoder(
    private val audioSource: Int,
    private val noiseSuppression: Boolean,
    private val baseTimeUs: Long,
    private val sink: EncodedSink,
) {
    private var record: AudioRecord? = null
    private var codec: MediaCodec? = null
    private var thread: Thread? = null
    private var suppressor: NoiseSuppressor? = null

    @Volatile
    private var running = false

    @Volatile
    var muted = false

    /**
     * Sound delay in milliseconds. Camera video comes over Wi-Fi and reaches the stream a little
     * after the sound from this phone's microphone, so the sound is held back by this much to line
     * the two up. Can be changed while live.
     */
    @Volatile
    var delayMs: Int = 0
        set(value) { field = value.coerceIn(0, MAX_DELAY_MS) }

    /** Live input level 0..1 for the on-screen meter. */
    @Volatile
    var level = 0f
        private set

    @SuppressLint("MissingPermission")
    fun start(preferredDevice: AudioDeviceInfo?) {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = maxOf(minBuf, FRAME_BYTES_MONO * 4)
        val rec = AudioRecord(audioSource, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IllegalStateException("Microphone could not be opened")
        }
        if (preferredDevice != null) rec.setPreferredDevice(preferredDevice)
        if (noiseSuppression && NoiseSuppressor.isAvailable()) {
            suppressor = try { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Throwable) { null }
        }
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES_MONO * 2 * 2)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
        rec.startRecording()
        record = rec
        codec = enc
        running = true
        thread = Thread({ loop(rec, enc) }, "AudioEncoder").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun setPreferredDevice(device: AudioDeviceInfo?) {
        try { record?.setPreferredDevice(device) } catch (_: Throwable) {}
    }

    /** One captured block of stereo PCM waiting out the sound delay. */
    private class PcmFrame(val data: ByteArray) {
        var samples = 0
        var captureUs = 0L
    }

    private fun loop(rec: AudioRecord, enc: MediaCodec) {
        val mono = ByteArray(FRAME_BYTES_MONO)
        val info = MediaCodec.BufferInfo()
        val silence = ByteArray(FRAME_BYTES_MONO * 2)
        val pending = ArrayDeque<PcmFrame>()   // captured, still inside the delay window
        val pool = ArrayDeque<PcmFrame>()      // reused buffers, so nothing is allocated per frame
        var pendingSamples = 0L
        var samplesIn = 0L
        var startUs = -1L
        var nextPtsUs = -1L                    // where the next encoded frame should start
        while (running) {
            val read = rec.read(mono, 0, mono.size)
            if (read <= 0) {
                if (read < 0) Thread.sleep(5)
                continue
            }
            if (startUs < 0) startUs = System.nanoTime() / 1000 - baseTimeUs
            val samples = read / 2
            val frame = pool.removeFirstOrNull() ?: PcmFrame(ByteArray(FRAME_BYTES_MONO * 2))
            val stereo = frame.data
            // Level meter + mute + mono -> stereo duplication.
            var peak = 0
            for (i in 0 until samples) {
                val lo = mono[i * 2].toInt() and 0xFF
                val hi = mono[i * 2 + 1].toInt()
                val s = (hi shl 8) or lo
                val a = if (s < 0) -s else s
                if (a > peak) peak = a
                val o = i * 4
                if (muted) {
                    stereo[o] = 0; stereo[o + 1] = 0; stereo[o + 2] = 0; stereo[o + 3] = 0
                } else {
                    stereo[o] = mono[i * 2]; stereo[o + 1] = mono[i * 2 + 1]
                    stereo[o + 2] = mono[i * 2]; stereo[o + 3] = mono[i * 2 + 1]
                }
            }
            level = if (muted) 0f else (peak / 32768f).coerceIn(0f, 1f)
            frame.samples = samples
            frame.captureUs = startUs + samplesIn * 1_000_000L / SAMPLE_RATE
            samplesIn += samples
            pending.addLast(frame)
            pendingSamples += samples

            // Release every frame that has waited out the delay. Its timestamp is moved later by
            // the delay, so the stream plays it in step with the (later) camera video.
            val delay = delayMs
            val delayUs = delay * 1000L
            val delaySamples = delay.toLong() * SAMPLE_RATE / 1000
            try {
                while (pending.isNotEmpty() && pendingSamples - pending.first().samples >= delaySamples) {
                    val head = pending.removeFirst()
                    pendingSamples -= head.samples
                    val durUs = head.samples * 1_000_000L / SAMPLE_RATE
                    val ptsUs = head.captureUs + delayUs
                    if (nextPtsUs >= 0 && ptsUs + durUs / 2 < nextPtsUs) {
                        // The delay was shortened: skip a little sound to catch up.
                        pool.addLast(head)
                        continue
                    }
                    if (nextPtsUs >= 0) {
                        // The delay was lengthened: fill the gap with silence so the sound has no holes.
                        while (running && ptsUs - nextPtsUs >= FRAME_US) {
                            feed(enc, info, silence, silence.size, nextPtsUs)
                            nextPtsUs += FRAME_US
                        }
                    }
                    val outPts = if (nextPtsUs >= 0) maxOf(ptsUs, nextPtsUs) else ptsUs
                    feed(enc, info, head.data, head.samples * 4, outPts)
                    nextPtsUs = outPts + durUs
                    pool.addLast(head)
                }
                drain(enc, info)
            } catch (t: Throwable) {
                if (running) Log.e(TAG, "audio encode error", t)
            }
        }
    }

    /** Queues one block of PCM, waiting briefly for a free encoder buffer if needed. */
    private fun feed(enc: MediaCodec, info: MediaCodec.BufferInfo, data: ByteArray, length: Int, ptsUs: Long) {
        repeat(20) {
            if (!running) return
            val inIndex = enc.dequeueInputBuffer(10_000)
            if (inIndex >= 0) {
                val inBuf = enc.getInputBuffer(inIndex) ?: return
                inBuf.clear()
                val len = minOf(length, inBuf.remaining())
                inBuf.put(data, 0, len)
                enc.queueInputBuffer(inIndex, 0, len, ptsUs, 0)
                drain(enc, info)
                return
            }
            drain(enc, info)
        }
    }

    private fun drain(enc: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val outIndex = enc.dequeueOutputBuffer(info, 0)
            if (outIndex < 0) return
            try {
                val buf = enc.getOutputBuffer(outIndex)
                val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (buf != null && info.size > 0 && !isConfig) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    sink.onAudioPacket(buf, info)
                }
            } finally {
                enc.releaseOutputBuffer(outIndex, false)
            }
        }
    }

    fun stop() {
        running = false
        try { thread?.join(500) } catch (_: Throwable) {}
        try { record?.stop() } catch (_: Throwable) {}
        try { record?.release() } catch (_: Throwable) {}
        try { suppressor?.release() } catch (_: Throwable) {}
        try { codec?.stop() } catch (_: Throwable) {}
        try { codec?.release() } catch (_: Throwable) {}
        record = null
        codec = null
    }

    companion object {
        private const val TAG = "AudioEncoder"
        const val SAMPLE_RATE = 48_000
        private const val FRAME_SAMPLES = 1024
        private const val FRAME_BYTES_MONO = FRAME_SAMPLES * 2 // 1024 samples, 16-bit
        private const val FRAME_US = FRAME_SAMPLES * 1_000_000L / SAMPLE_RATE
        const val MAX_DELAY_MS = 1000
    }
}
