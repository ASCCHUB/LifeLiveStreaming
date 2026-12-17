package com.lifelive.streaming.director

import android.media.MediaRecorder

enum class SlotStatus { EMPTY, CONNECTING, CONNECTED, RECONNECTING }

/** Slot reserved for a shared computer screen (the projector / slides). */
const val SCREEN_SLOT = 4

/** The order the director screen shows inputs in: phone cameras, director camera, screen. */
val SLOT_ORDER = listOf(1, 2, 3, 0, SCREEN_SLOT)

data class CameraSlot(
    val id: Int,
    val status: SlotStatus = SlotStatus.EMPTY,
    val name: String = "",
    val device: String = "",
    val battery: Int? = null,
    val charging: Boolean = false,
    val kbps: Int = 0,
    val fps: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val facing: String = "",
    val torch: Boolean = false,
) {
    val label: String get() = when (id) {
        0 -> "CAM D"
        SCREEN_SLOT -> "SCREEN"
        else -> "CAM $id"
    }

    /** One-letter name on the CUT buttons. */
    val shortLabel: String get() = when (id) {
        0 -> "D"
        SCREEN_SLOT -> "S"
        else -> "$id"
    }
    val isLocal: Boolean get() = id == 0
    val isOnline: Boolean get() = status == SlotStatus.CONNECTED

    /** 0..4 bars, from frame rate and how much the camera is sending. */
    val signalBars: Int
        get() = when {
            status != SlotStatus.CONNECTED -> 0
            isLocal -> 4
            fps >= 25 && kbps > 600 -> 4
            fps >= 20 -> 3
            fps >= 12 -> 2
            else -> 1
        }
}

enum class LiveStatus { OFFLINE, CONNECTING, LIVE, RECONNECTING }

/**
 * Output resolution. Bitrates are for 30 fps; [StudioSettings] scales them for other frame rates.
 * [videoBitrate] is what goes to Facebook, [cameraBitrate] is the Wi-Fi link from each camera phone.
 */
enum class Quality(val label: String, val width: Int, val height: Int, val videoBitrate: Int, val cameraBitrate: Int) {
    SD480("480p SD", 848, 480, 1_500_000, 1_500_000),
    HD720("720p HD", 1280, 720, 3_500_000, 3_000_000),
    FHD1080("1080p Full HD", 1920, 1080, 6_000_000, 6_000_000),
}

/** Output frame rate. 25 fps avoids flicker under 50 Hz mains lighting. */
enum class FrameRate(val label: String, val fps: Int) {
    FPS25("25 fps", 25),
    FPS30("30 fps", 30),
    FPS60("60 fps", 60),
}

enum class AudioMode(val label: String, val source: Int) {
    STANDARD("Standard", MediaRecorder.AudioSource.MIC),
    CAMCORDER("Camcorder (video tuned)", MediaRecorder.AudioSource.CAMCORDER),
    VOICE("Voice (noise reduction)", MediaRecorder.AudioSource.VOICE_COMMUNICATION),
    RAW("Raw / unprocessed", MediaRecorder.AudioSource.UNPROCESSED),
}

/** Camera switch style. [durationMs] 0 = hard cut, otherwise a crossfade of that length. */
enum class Transition(val label: String, val durationMs: Int) {
    CUT("Cut", 0),
    FADE_SHORT("Fade 0.3 s", 300),
    FADE_MEDIUM("Fade 0.6 s", 600),
    FADE_LONG("Fade 1 s", 1000),
    FADE_SLOW("Fade 2 s", 2000),
}

data class StudioSettings(
    val rtmpUrl: String = FACEBOOK_RTMPS,
    val streamKey: String = "",
    val quality: Quality = Quality.HD720,
    val frameRate: FrameRate = FrameRate.FPS30,
    val portrait: Boolean = false,
    val fill: Boolean = true,
    val audioMode: AudioMode = AudioMode.CAMCORDER,
    val noiseSuppression: Boolean = false,
    /** Holds the sound back so it lines up with camera video, which arrives a little late over Wi-Fi. */
    val audioDelayMs: Int = DEFAULT_AUDIO_DELAY_MS,
    /** How a camera switch looks on the stream. */
    val transition: Transition = Transition.FADE_SHORT,
) {
    val outputWidth: Int get() = if (portrait) quality.height else quality.width
    val outputHeight: Int get() = if (portrait) quality.width else quality.height
    val fps: Int get() = frameRate.fps

    /** 60 fps needs about 1.5x the bits of 30 fps for the same picture quality. */
    private val fpsFactor: Float get() = when {
        fps > 30 -> 1.5f
        else -> fps / 30f
    }
    val videoBitrate: Int get() = (quality.videoBitrate * fpsFactor).toInt()
    val cameraBitrate: Int get() = (quality.cameraBitrate * fpsFactor).toInt()

    /** Short label for the top bar, e.g. "720p30 · 16:9". */
    val outputLabel: String
        get() = "${quality.label.substringBefore(' ')}$fps · ${if (portrait) "9:16" else "16:9"}"

    fun fullUrl(): String {
        val base = rtmpUrl.trim()
        val key = streamKey.trim()
        if (key.isEmpty()) return base
        return if (base.endsWith("/")) base + key else "$base/$key"
    }

    companion object {
        const val FACEBOOK_RTMPS = "rtmps://live-api-s.facebook.com:443/rtmp/"
        const val DEFAULT_AUDIO_DELAY_MS = 150
        const val MAX_AUDIO_DELAY_MS = 1000
    }
}

data class PairingInfo(
    val ip: String?,
    val port: Int,
    val code: String,
    val fingerprint: String = "",
) {
    val url: String? get() = ip?.let { "https://$it:$port/?c=$code" }
    /** Page that SHOWS the program output (for a projector / TV / big screen). */
    val screenUrl: String? get() = ip?.let { "https://$it:$port/screen?c=$code" }
    val hostPort: String? get() = ip?.let { "$it:$port" }
}

data class AudioInput(val id: Int, val label: String)
