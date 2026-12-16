package com.lifelive.streaming.camera

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.max
import kotlin.math.roundToInt

/** What the phone's screen share is doing, shown on the share screen. */
data class ShareState(
    val phase: Phase = Phase.IDLE,
    val slotLabel: String = "",
    val tally: String = "off",
    val message: String = "",
) {
    enum class Phase { IDLE, CONNECTING, SHARING, RETRYING, STOPPED, FAILED }
}

/**
 * Shares this phone's screen with a director, the same way a computer does from the camera
 * page: join with kind "screen", send one WebRTC offer, then report status every second.
 * Phone browsers can't share their screen, so Android phones use this native client.
 */
class ScreenShareClient(
    context: Context,
    private val directorUrl: String,
    private val projectionData: Intent,
    private val deviceName: String,
    private val onState: (ShareState) -> Unit,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val base: String
    private val code: String
    private val host: String
    private val clientId = "screen-" + (Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID) ?: "phone")

    private val egl: EglBase = EglBase.create()
    private var factory: PeerConnectionFactory? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var helper: SurfaceTextureHelper? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var pc: PeerConnection? = null
    private var sender: RtpSender? = null

    @Volatile private var token: String? = null
    @Volatile private var slot: Int = 0
    @Volatile private var fps = 30
    @Volatile private var maxBitrate = 3_000_000
    @Volatile private var configVersion = -1
    @Volatile private var stopped = false
    @Volatile private var needsReconnect = false
    private var loopJob: Job? = null
    private var state = ShareState()

    init {
        val uri = Uri.parse(directorUrl)
        host = uri.host ?: ""
        base = "https://${uri.host}:${if (uri.port > 0) uri.port else 8443}"
        code = uri.getQueryParameter("c") ?: ""
    }

    fun start() {
        update(ShareState(ShareState.Phase.CONNECTING, message = "Connecting to the director…"))
        loopJob = scope.launch {
            try {
                setUpCapture()
            } catch (t: Throwable) {
                Log.e(TAG, "screen capture failed", t)
                update(ShareState(ShareState.Phase.FAILED, message = "This phone's screen could not be captured."))
                return@launch
            }
            var attempt = 0
            var lastStatusOk = 0L
            while (isActive && !stopped) {
                if (pc == null || needsReconnect) {
                    needsReconnect = false
                    val result = runCatching { connect() }
                    val err = result.exceptionOrNull()?.message
                    if (result.isSuccess) {
                        attempt = 0
                    } else if (err == "bad_code" || err == "full") {
                        update(ShareState(ShareState.Phase.FAILED, message =
                            if (err == "full") "The director already has a screen connected."
                            else "The pairing code changed. Scan the director's QR code again."))
                        return@launch
                    } else {
                        attempt++
                        closePc()
                        update(state.copy(phase = ShareState.Phase.RETRYING, message = "Can't reach the director. Retrying…"))
                        delay(minOf(1000L * attempt, 5000L))
                        continue
                    }
                }
                runCatching { status() }.onSuccess { lastStatusOk = System.currentTimeMillis() }
                if (System.currentTimeMillis() - lastStatusOk > 6000 && lastStatusOk != 0L) {
                    needsReconnect = true
                    lastStatusOk = 0L
                }
                delay(1000)
            }
        }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        val t = token
        scope.launch {
            if (t != null) runCatching { post("leave", JSONObject().put("token", t), 2000) }
            release()
            scope.cancel()
        }
        update(ShareState(ShareState.Phase.STOPPED, message = "Screen sharing stopped."))
    }

    // ---------------- capture ----------------

    private fun setUpCapture() {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
        )
        val f = PeerConnectionFactory.builder()
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .createPeerConnectionFactory()
        factory = f
        val cap = ScreenCapturerAndroid(projectionData, object : MediaProjection.Callback() {
            override fun onStop() {
                if (!stopped) {
                    update(ShareState(ShareState.Phase.STOPPED, message = "Screen sharing was stopped on this phone."))
                    stop()
                }
            }
        })
        val h = SurfaceTextureHelper.create("ScreenShare", egl.eglBaseContext)
        val src = f.createVideoSource(true)
        cap.initialize(h, appContext, src.capturerObserver)
        val (w, hgt) = captureSize()
        cap.startCapture(w, hgt, fps)
        capturer = cap
        helper = h
        source = src
        track = f.createVideoTrack("screen", src)
    }

    /** The phone screen's own shape, scaled so its long side is at most 1280 pixels. */
    private fun captureSize(): Pair<Int, Int> {
        val m = appContext.resources.displayMetrics
        val long = max(m.widthPixels, m.heightPixels).coerceAtLeast(1)
        val scale = minOf(1f, 1280f / long)
        fun even(v: Int) = (v * scale).roundToInt() / 2 * 2
        return even(m.widthPixels) to even(m.heightPixels)
    }

    // ---------------- signalling ----------------

    private fun connect() {
        closePc()
        val j = post("join", JSONObject()
            .put("code", code).put("clientId", clientId).put("name", "Phone screen")
            .put("device", deviceName).put("kind", "screen").put("slot", 0), 8000)
        if (!j.optBoolean("ok")) throw IllegalStateException(j.optString("error", "join"))
        acceptJoin(j)

        val f = factory ?: throw IllegalStateException("no factory")
        val gathered = CountDownLatch(1)
        val ref = AtomicReference<PeerConnection?>(null)
        val observer = object : PeerConnection.Observer {
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {
                if (s == PeerConnection.IceGatheringState.COMPLETE) gathered.countDown()
            }
            override fun onIceCandidate(c: IceCandidate?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(d: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onTrack(t: RtpTransceiver?) {}
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState?) {
                if (ref.get() !== pc) return
                when (s) {
                    PeerConnection.PeerConnectionState.CONNECTED ->
                        update(state.copy(phase = ShareState.Phase.SHARING, message = "Sharing this phone's screen."))
                    PeerConnection.PeerConnectionState.FAILED,
                    PeerConnection.PeerConnectionState.CLOSED -> needsReconnect = true
                    PeerConnection.PeerConnectionState.DISCONNECTED ->
                        update(state.copy(phase = ShareState.Phase.RETRYING, message = "Weak Wi-Fi…"))
                    else -> {}
                }
            }
        }
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val peer = f.createPeerConnection(config, observer) ?: throw IllegalStateException("pc")
        ref.set(peer)
        pc = peer
        val t = track ?: throw IllegalStateException("no track")
        val tr = peer.addTransceiver(
            t, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("screen"))
        )
        sender = tr.sender

        val offer = awaitCreate { peer.createOffer(it, MediaConstraints()) } ?: throw IllegalStateException("offer")
        if (!awaitSet { peer.setLocalDescription(it, offer) }) throw IllegalStateException("local")
        gathered.await(3, TimeUnit.SECONDS)
        val sdp = peer.localDescription?.description ?: throw IllegalStateException("sdp")

        var res = post("offer", JSONObject().put("token", token).put("sdp", sdp), 15000)
        if (!res.optBoolean("ok") && res.optString("error") == "rejoin") {
            val again = post("join", JSONObject()
                .put("code", code).put("clientId", clientId).put("name", "Phone screen")
                .put("device", deviceName).put("kind", "screen").put("slot", slot), 8000)
            if (!again.optBoolean("ok")) throw IllegalStateException(again.optString("error", "join"))
            acceptJoin(again)
            res = post("offer", JSONObject().put("token", token).put("sdp", sdp), 15000)
        }
        if (!res.optBoolean("ok")) throw IllegalStateException(res.optString("error", "offer"))
        val answer = SessionDescription(SessionDescription.Type.ANSWER, res.optString("sdp"))
        if (!awaitSet { peer.setRemoteDescription(it, answer) }) throw IllegalStateException("remote")
        applyBitrate()
    }

    private fun acceptJoin(j: JSONObject) {
        token = j.optString("token")
        slot = j.optInt("slot")
        j.optJSONObject("config")?.let { readConfig(it) }
        if (j.has("configVersion")) configVersion = j.optInt("configVersion")
        update(state.copy(slotLabel = if (slot == 4) "SCREEN" else "CAM $slot"))
    }

    private fun readConfig(c: JSONObject) {
        fps = c.optInt("fps", fps).coerceIn(5, 60)
        maxBitrate = c.optInt("maxBitrate", maxBitrate)
    }

    private fun status() {
        val t = token ?: return
        val r = post("status", JSONObject()
            .put("token", t).put("facing", "screen").put("fps", fps)
            .put("width", captureSize().first).put("height", captureSize().second), 5000)
        if (!r.optBoolean("ok")) {
            if (r.optString("error") == "rejoin") needsReconnect = true
            return
        }
        val tally = r.optString("tally", "off")
        if (tally != state.tally) update(state.copy(tally = tally))
        val v = r.optInt("configVersion", configVersion)
        if (v != configVersion) {
            configVersion = v
            r.optJSONObject("config")?.let {
                val oldFps = fps
                readConfig(it)
                if (fps != oldFps) {
                    val (w, h) = captureSize()
                    runCatching { capturer?.changeCaptureFormat(w, h, fps) }
                }
                applyBitrate()
            }
        }
    }

    private fun applyBitrate() {
        val s = sender ?: return
        runCatching {
            val p = s.parameters
            p.encodings.firstOrNull()?.let {
                it.maxBitrateBps = maxBitrate
                it.maxFramerate = fps
            }
            // Keep slides and text sharp; drop frames instead of blurring.
            p.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            s.setParameters(p)
        }
    }

    // ---------------- helpers ----------------

    private fun update(s: ShareState) {
        state = s
        onState(s)
    }

    private fun closePc() {
        val p = pc ?: return
        pc = null
        sender = null
        runCatching { p.dispose() }
    }

    private fun release() {
        closePc()
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        runCatching { track?.dispose() }
        runCatching { source?.dispose() }
        runCatching { helper?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { egl.release() }
        capturer = null; track = null; source = null; helper = null; factory = null
    }

    private fun awaitCreate(block: (SdpObserver) -> Unit): SessionDescription? {
        val latch = CountDownLatch(1)
        var result: SessionDescription? = null
        block(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) { result = sdp; latch.countDown() }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) { latch.countDown() }
            override fun onSetFailure(error: String?) {}
        })
        latch.await(5, TimeUnit.SECONDS)
        return result
    }

    private fun awaitSet(block: (SdpObserver) -> Unit): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        block(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onSetSuccess() { ok = true; latch.countDown() }
            override fun onCreateFailure(error: String?) {}
            override fun onSetFailure(error: String?) { latch.countDown() }
        })
        latch.await(5, TimeUnit.SECONDS)
        return ok
    }

    /**
     * POST to the director's API. The director uses its own self-signed certificate, so it is
     * accepted for the director's address only (the same rule the camera WebView uses).
     */
    private fun post(path: String, body: JSONObject, timeoutMs: Int): JSONObject {
        val conn = URL("$base/api/$path").openConnection() as HttpsURLConnection
        try {
            conn.sslSocketFactory = trustingFactory
            conn.hostnameVerifier = HostnameVerifier { h, _ -> h == host }
            conn.requestMethod = "POST"
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: "{}"
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "ScreenShare"

        private val trustingFactory: SSLSocketFactory by lazy {
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), SecureRandom()) }.socketFactory
        }

        fun deviceName(): String = (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL).trim()
    }
}
