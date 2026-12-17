package com.lifelive.streaming.director

import android.content.Context
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/**
 * Tiny HTTPS server running on the director phone.
 *
 *  GET  /            -> the camera web page (works in Safari on iPhone and Chrome on Android)
 *  POST /api/join    -> pairing with the 6-digit code, assigns a camera slot
 *  POST /api/offer   -> WebRTC offer in, answer out
 *  POST /api/status  -> heartbeat (battery, bitrate...) in, tally light + commands out
 *  POST /api/leave   -> camera leaves
 *
 * Plain HTTPS requests are used instead of WebSockets on purpose: Safari handles them
 * reliably with a locally generated certificate.
 */
class SignalServer(
    private val context: Context,
    port: Int,
    private val api: Api,
) : NanoHTTPD(port) {

    fun interface Api {
        fun handle(path: String, body: JSONObject, remoteIp: String): JSONObject
    }

    private val page: ByteArray by lazy {
        context.assets.open("web/camera.html").use { it.readBytes() }
    }

    private val screenPage: ByteArray by lazy {
        context.assets.open("web/screen.html").use { it.readBytes() }
    }

    override fun serve(session: IHTTPSession): Response {
        return try {
            val uri = session.uri ?: "/"
            when {
                session.method == Method.GET && (uri == "/" || uri == "/index.html" || uri == "/camera") -> {
                    noCache(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page.inputStream(), page.size.toLong()))
                }
                session.method == Method.GET && (uri == "/screen" || uri == "/screen/" || uri == "/projector") -> {
                    noCache(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", screenPage.inputStream(), screenPage.size.toLong()))
                }
                session.method == Method.GET && uri == "/ping" -> {
                    noCache(newFixedLengthResponse(Response.Status.OK, "text/plain", "ok"))
                }
                session.method == Method.POST && uri.startsWith("/api/") -> {
                    val body = readBody(session)
                    val json = try { JSONObject(body.ifBlank { "{}" }) } catch (_: Throwable) { JSONObject() }
                    val result = api.handle(uri.removePrefix("/api/"), json, session.remoteIpAddress ?: "")
                    noCache(newFixedLengthResponse(Response.Status.OK, "application/json", result.toString()))
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "serve failed", t)
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", "{\"ok\":false,\"error\":\"server\"}")
        }
    }

    private fun readBody(session: IHTTPSession): String {
        val length = session.headers["content-length"]?.toIntOrNull() ?: return ""
        if (length <= 0 || length > MAX_BODY) return ""
        val buf = ByteArray(length)
        var read = 0
        val input = session.inputStream
        while (read < length) {
            val r = input.read(buf, read, length - read)
            if (r < 0) break
            read += r
        }
        return String(buf, 0, read, Charsets.UTF_8)
    }

    private fun noCache(r: Response): Response {
        r.addHeader("Cache-Control", "no-store")
        r.addHeader("X-Content-Type-Options", "nosniff")
        return r
    }

    companion object {
        private const val TAG = "SignalServer"
        private const val MAX_BODY = 256 * 1024
    }
}
