package com.lifelive.streaming.director

/**
 * Small edits to the SDP answer the director sends back to a camera phone.
 *
 * Without hints, the phone's WebRTC sender starts at a few hundred kbps and only creeps up
 * to full quality over 10-30 seconds, sending a small, blurry picture in the meantime
 * (the "720p / 1080p never shows up" problem). On a local Wi-Fi link we know the bandwidth
 * is there, so we tell the sender (Safari, Chrome and the in-app WebView all honour these)
 * to start near the target bitrate and never fall below a sensible floor.
 */
internal object SdpTuning {

    private val NON_MEDIA_CODECS = setOf("rtx", "red", "ulpfec", "flexfec-03")

    fun withBitrateHints(sdp: String, maxBitrateBps: Int): String {
        val maxKbps = (maxBitrateBps / 1000).coerceAtLeast(300)
        val startKbps = (maxKbps * 7 / 10).coerceAtLeast(300)
        val minKbps = (maxKbps / 4).coerceAtLeast(150)
        val hints = "x-google-start-bitrate=$startKbps;x-google-min-bitrate=$minKbps;x-google-max-bitrate=$maxKbps"

        val sep = if (sdp.contains("\r\n")) "\r\n" else "\n"
        val lines = sdp.split(sep).let { if (it.lastOrNull().isNullOrEmpty()) it.dropLast(1) else it }

        // Pass 1: payload types of the real video codecs (not retransmission / FEC helpers).
        val videoPts = mutableSetOf<String>()
        val ptsWithFmtp = mutableSetOf<String>()
        var inVideo = false
        for (line in lines) {
            if (line.startsWith("m=")) inVideo = line.startsWith("m=video")
            if (!inVideo) continue
            if (line.startsWith("a=rtpmap:")) {
                val pt = line.substringAfter("a=rtpmap:").substringBefore(' ')
                val codec = line.substringAfter(' ').substringBefore('/').lowercase()
                if (codec !in NON_MEDIA_CODECS) videoPts += pt
            } else if (line.startsWith("a=fmtp:")) {
                ptsWithFmtp += line.substringAfter("a=fmtp:").substringBefore(' ')
            }
        }
        if (videoPts.isEmpty()) return sdp

        // Pass 2: rewrite.
        val out = ArrayList<String>(lines.size + 8)
        inVideo = false
        var sawBandwidth = false
        for (line in lines) {
            if (line.startsWith("m=")) {
                inVideo = line.startsWith("m=video")
                sawBandwidth = false
            }
            if (!inVideo) {
                out += line
                continue
            }
            when {
                line.startsWith("b=") -> {
                    sawBandwidth = true
                    out += line
                }
                line.startsWith("c=") -> {
                    out += line
                    if (!sawBandwidth) {
                        out += "b=AS:$maxKbps"
                        sawBandwidth = true
                    }
                }
                line.startsWith("a=fmtp:") -> {
                    val pt = line.substringAfter("a=fmtp:").substringBefore(' ')
                    out += if (pt in videoPts && !line.contains("x-google-")) "$line;$hints" else line
                }
                line.startsWith("a=rtpmap:") -> {
                    out += line
                    val pt = line.substringAfter("a=rtpmap:").substringBefore(' ')
                    // Codecs such as VP8 have no fmtp line of their own: add one.
                    if (pt in videoPts && pt !in ptsWithFmtp) out += "a=fmtp:$pt $hints"
                }
                else -> out += line
            }
        }
        return out.joinToString(sep) + sep
    }
}
