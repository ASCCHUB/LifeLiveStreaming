package com.lifelive.streaming.director

import android.media.MediaRecorder

enum class SlotStatus { EMPTY, CONNECTING, CONNECTED, RECONNECTING }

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
    val label: String get() = if (id == 0) "CAM D" else "CAM $id"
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

enum class Quality(val label: String, val width: Int, val height: Int, val videoBitrate: Int, val cameraBitrate: Int) {
    HD720("720p HD", 1280, 720, 3_500_000, 2_500_000),
    FHD1080("1080p Full HD", 1920, 1080, 6_000_000, 5_000_000),
}

enum class AudioMode(val label: String, val source: Int) {
    STANDARD("Standard", MediaRecorder.AudioSource.MIC),
    CAMCORDER("Camcorder (video tuned)", MediaRecorder.AudioSource.CAMCORDER),
    VOICE("Voice (noise reduction)", MediaRecorder.AudioSource.VOICE_COMMUNICATION),
    RAW("Raw / unprocessed", MediaRecorder.AudioSource.UNPROCESSED),
}

data class StudioSettings(
    val rtmpUrl: String = FACEBOOK_RTMPS,
    val streamKey: String = "",
    val quality: Quality = Quality.HD720,
    val portrait: Boolean = false,
    val fill: Boolean = true,
    val audioMode: AudioMode = AudioMode.CAMCORDER,
    val noiseSuppression: Boolean = false,
) {
    val outputWidth: Int get() = if (portrait) quality.height else quality.width
    val outputHeight: Int get() = if (portrait) quality.width else quality.height

    fun fullUrl(): String {
        val base = rtmpUrl.trim()
        val key = streamKey.trim()
        if (key.isEmpty()) return base
        return if (base.endsWith("/")) base + key else "$base/$key"
    }

    companion object {
        const val FACEBOOK_RTMPS = "rtmps://live-api-s.facebook.com:443/rtmp/"
    }
}

data class PairingInfo(
    val ip: String?,
    val port: Int,
    val code: String,
    val fingerprint: String = "",
) {
    val url: String? get() = ip?.let { "https://$it:$port/?c=$code" }
    val hostPort: String? get() = ip?.let { "$it:$port" }
}

data class AudioInput(val id: Int, val label: String)
