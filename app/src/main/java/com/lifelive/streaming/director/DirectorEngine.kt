package com.lifelive.streaming.director

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.lifelive.streaming.data.SettingsRepo
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * The heart of the director phone. Owns:
 *  - the 5 input slots (0 = this phone's camera, 1..3 = paired phones, 4 = shared computer screen)
 *  - the program switcher (which slot is on air)
 *  - the HTTPS pairing / signalling server
 *  - the RTMPS broadcast to Facebook
 *
 * It is an application-wide singleton so the broadcast survives screen rotation and
 * the activity being recreated.
 */
class DirectorEngine(context: Context) {

    private val app = context.applicationContext
    private val repo = SettingsRepo(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())

    val eglBase: EglBase = EglBase.create()
    val buses: Array<FrameBus> = Array(SLOT_COUNT) { FrameBus() }
    val program = ProgramRenderer(eglBase)
    private val hub = WebRtcHub(app, eglBase, buses) { slot, state -> onPeerState(slot, state) }

    // ---------------- observable state for the UI ----------------

    private val _slots = MutableStateFlow(List(SLOT_COUNT) { CameraSlot(it) })
    val slots: StateFlow<List<CameraSlot>> = _slots.asStateFlow()

    private val _programSlot = MutableStateFlow(1)
    val programSlot: StateFlow<Int> = _programSlot.asStateFlow()

    private val _settings = MutableStateFlow(repo.load())
    val settings: StateFlow<StudioSettings> = _settings.asStateFlow()

    private val _live = MutableStateFlow(LiveStatus.OFFLINE)
    val live: StateFlow<LiveStatus> = _live.asStateFlow()

    private val _liveSince = MutableStateFlow(0L)
    val liveSince: StateFlow<Long> = _liveSince.asStateFlow()

    private val _uploadKbps = MutableStateFlow(0)
    val uploadKbps: StateFlow<Int> = _uploadKbps.asStateFlow()

    /** 0..4 bars for the Facebook upload connection. */
    private val _netQuality = MutableStateFlow(0)
    val netQuality: StateFlow<Int> = _netQuality.asStateFlow()

    private val _micMuted = MutableStateFlow(false)
    val micMuted: StateFlow<Boolean> = _micMuted.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _pairing = MutableStateFlow<PairingInfo?>(null)
    val pairing: StateFlow<PairingInfo?> = _pairing.asStateFlow()

    private val _inputs = MutableStateFlow<List<AudioInput>>(emptyList())
    val audioInputs: StateFlow<List<AudioInput>> = _inputs.asStateFlow()

    private val _selectedInput = MutableStateFlow<Int?>(null)
    val selectedInput: StateFlow<Int?> = _selectedInput.asStateFlow()

    private val _localFront = MutableStateFlow(false)
    val localFront: StateFlow<Boolean> = _localFront.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    // ---------------- internals ----------------

    private class Session(
        val slot: Int,
        val clientId: String,
        @Volatile var token: String,
        @Volatile var lastSeen: Long,
    ) {
        val commands = ConcurrentLinkedQueue<JSONObject>()
    }

    private val viewerSeen = ConcurrentHashMap<String, Long>()
    private val _screenViewers = MutableStateFlow(0)
    /** How many projector / big-screen pages are showing the program output. */
    val screenViewers: StateFlow<Int> = _screenViewers.asStateFlow()

    private val sessionLock = Any()
    private val sessions = ConcurrentHashMap<Int, Session>()
    private val failedJoins = ConcurrentHashMap<String, MutableList<Long>>()
    private val configVersion = AtomicInteger(1)

    private var server: SignalServer? = null
    private var announcer: NsdAnnouncer? = null
    private var loopJob: Job? = null
    private var output: LiveOutput? = null
    private var lastBytes = 0L
    private var cleanSeconds = 0
    @Volatile private var started = false
    @Volatile private var userStopped = false

    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refreshInputs()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refreshInputs()
    }

    init {
        program.fill = _settings.value.fill
        hub.programShape = {
            val s = _settings.value
            if (s.fill) s.outputWidth to s.outputHeight else null
        }
        program.transitionMs = _settings.value.transition.durationMs
        program.select(buses[_programSlot.value])
    }

    // =====================================================================
    // Lifecycle
    // =====================================================================

    fun start() {
        if (started) return
        started = true
        program.select(buses[_programSlot.value])
        try { audioManager.registerAudioDeviceCallback(deviceCallback, main) } catch (_: Throwable) {}
        refreshInputs()
        scope.launch(Dispatchers.IO) { startNetwork() }
        loopJob = scope.launch {
            var tick = 0
            while (isActive) {
                delay(1000)
                tick++
                healthCheck()
                checkLocalCamera()
                updateOutputStats()
                if (tick % 10 == 0) checkIpChanged()
            }
        }
    }

    /** Stop everything (leaving the control room). */
    fun shutdown() {
        if (!started) return
        started = false
        stopLive()
        loopJob?.cancel()
        loopJob = null
        stopNetwork()
        synchronized(sessionLock) {
            sessions.clear()
        }
        hub.closeAll()
        wantLocalCamera = false
        hub.closeAllViewers()
        viewerSeen.clear()
        _screenViewers.value = 0
        hub.stopLocalCamera()
        _slots.value = List(SLOT_COUNT) { CameraSlot(it) }
        try { audioManager.unregisterAudioDeviceCallback(deviceCallback) } catch (_: Throwable) {}
    }

    private fun startNetwork() {
        val ip = NetUtils.localIpv4()
        if (ip == null) {
            _pairing.value = PairingInfo(null, 0, repo.pairingCode())
            _events.tryEmit("Connect this phone to Wi-Fi (or turn on its hotspot) to pair cameras.")
            return
        }
        try {
            val cert = CertManager.load(app, ip)
            val factory = NanoHTTPD.makeSSLSocketFactory(cert.keyStore, cert.keyManagerFactory)
            var srv: SignalServer? = null
            var port = 0
            for (p in BASE_PORT until BASE_PORT + 10) {
                try {
                    val s = SignalServer(app, p, api)
                    s.makeSecure(factory, null)
                    s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
                    srv = s
                    port = p
                    break
                } catch (e: IOException) {
                    Log.w(TAG, "port $p busy")
                }
            }
            if (srv == null) {
                _events.tryEmit("Could not start the pairing server.")
                return
            }
            server = srv
            _pairing.value = PairingInfo(ip, port, repo.pairingCode(), cert.sha256)
            announcer = NsdAnnouncer(app, port).also { it.register() }
        } catch (t: Throwable) {
            Log.e(TAG, "network start failed", t)
            _events.tryEmit("Pairing server error: ${t.message}")
        }
    }

    private fun stopNetwork() {
        try { announcer?.unregister() } catch (_: Throwable) {}
        announcer = null
        try { server?.stop() } catch (_: Throwable) {}
        server = null
    }

    private fun checkIpChanged() {
        val current = NetUtils.localIpv4()
        val known = _pairing.value?.ip
        if (current != known) {
            Log.i(TAG, "IP changed $known -> $current, restarting pairing server")
            stopNetwork()
            startNetwork()
        }
    }

    // =====================================================================
    // Switching
    // =====================================================================

    /** Put [slot] on air, as a cut or a crossfade (Settings › Transition). The broadcast keeps running. */
    fun cut(slot: Int) {
        if (slot !in 0 until SLOT_COUNT) return
        _programSlot.value = slot
        program.select(buses[slot])
    }

    // =====================================================================
    // Director phone camera (slot 0)
    // =====================================================================

    fun setLocalCamera(enabled: Boolean, quiet: Boolean = false) {
        wantLocalCamera = enabled
        if (enabled) localCamRestartAt = SystemClock.elapsedRealtime()
        scope.launch(Dispatchers.IO) {
            if (enabled) {
                val s = _settings.value
                val ok = hub.startLocalCamera(_localFront.value, s.quality.width, s.quality.height, s.fps)
                if (ok) {
                    updateSlot(0) {
                        it.copy(status = SlotStatus.CONNECTED, name = "This phone", device = Build.MODEL,
                            facing = if (_localFront.value) "front" else "back", fps = s.fps,
                            width = s.quality.width, height = s.quality.height)
                    }
                } else if (!quiet) {
                    _events.tryEmit("This phone's camera could not be opened.")
                }
            } else {
                hub.stopLocalCamera()
                updateSlot(0) { CameraSlot(0) }
            }
        }
    }

    @Volatile private var localCamRestartAt = 0L
    @Volatile private var wantLocalCamera = false

    /**
     * Android closes the camera when the screen locks or another app takes it, and it never
     * comes back by itself. If CAM D has been on but sent no picture for 3 s, reopen it.
     */
    private fun checkLocalCamera() {
        if (!wantLocalCamera || buses[0].hasSignal(3000)) return
        val now = SystemClock.elapsedRealtime()
        if (now - localCamRestartAt < 5000) return
        Log.w(TAG, "director camera stopped sending, reopening it")
        setLocalCamera(true, quiet = true)
    }

    fun flipLocalCamera() {
        if (!hub.isLocalCameraOn) return
        hub.switchLocalCamera()
        _localFront.update { !it }
        updateSlot(0) { it.copy(facing = if (_localFront.value) "front" else "back") }
    }

    // =====================================================================
    // Remote camera commands
    // =====================================================================

    fun sendCommand(slot: Int, action: String) {
        sessions[slot]?.commands?.add(JSONObject().put("action", action))
    }

    fun disconnectCamera(slot: Int) {
        if (slot == 0) {
            setLocalCamera(false)
            return
        }
        val s = synchronized(sessionLock) { sessions.remove(slot) } ?: return
        s.commands.add(JSONObject().put("action", "kicked"))
        scope.launch(Dispatchers.IO) { hub.closePeer(slot) }
        updateSlot(slot) { CameraSlot(slot) }
    }

    fun newPairingCode() {
        val code = repo.newPairingCode()
        synchronized(sessionLock) {
            for (slot in sessions.keys.toList()) {
                sessions.remove(slot)
                scope.launch(Dispatchers.IO) { hub.closePeer(slot) }
                updateSlot(slot) { CameraSlot(slot) }
            }
        }
        _pairing.update { it?.copy(code = code) }
    }

    // =====================================================================
    // Settings
    // =====================================================================

    fun updateSettings(transform: (StudioSettings) -> StudioSettings) {
        val old = _settings.value
        val new = transform(old)
        _settings.value = new
        repo.save(new)
        program.fill = new.fill
        program.transitionMs = new.transition.durationMs
        if (old.audioDelayMs != new.audioDelayMs) output?.setAudioDelay(new.audioDelayMs)
        if (old.quality != new.quality || old.frameRate != new.frameRate || old.portrait != new.portrait) {
            // Camera phones pick the new config up with their next heartbeat (within ~1 s).
            configVersion.incrementAndGet()
        }
        if ((old.quality != new.quality || old.frameRate != new.frameRate) && hub.isLocalCameraOn) {
            // The director's own camera was opened at the old size: reopen it at the new one.
            setLocalCamera(true)
        }
    }

    // =====================================================================
    // Audio
    // =====================================================================

    fun setMicMuted(muted: Boolean) {
        _micMuted.value = muted
        output?.setMuted(muted)
    }

    fun selectAudioInput(id: Int?) {
        _selectedInput.value = id
        output?.setPreferredInput(findInput(id))
    }

    private fun findInput(id: Int?): AudioDeviceInfo? {
        if (id == null) return null
        return try {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id == id }
        } catch (_: Throwable) { null }
    }

    private fun refreshInputs() {
        val list = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .mapNotNull { d ->
                    val label = when (d.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone microphone"
                        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired microphone"
                        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
                        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB microphone"
                        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line in"
                        else -> null
                    } ?: return@mapNotNull null
                    AudioInput(d.id, label)
                }
                .distinctBy { it.label }
        } catch (_: Throwable) { emptyList() }
        _inputs.value = list
        val selected = _selectedInput.value
        if (selected != null && list.none { it.id == selected }) {
            // The external mic was unplugged: fall back to the phone mic without stopping.
            _selectedInput.value = null
            output?.setPreferredInput(null)
            _events.tryEmit("External microphone disconnected - using the phone microphone.")
        }
    }

    // =====================================================================
    // Broadcast
    // =====================================================================

    fun startLive(): Boolean {
        if (_live.value != LiveStatus.OFFLINE) return false
        val s = _settings.value
        if (s.streamKey.isBlank() && !s.rtmpUrl.contains("?") && s.rtmpUrl.contains("facebook")) {
            _events.tryEmit("Enter your Facebook stream key in Settings first.")
            return false
        }
        userStopped = false
        val out = LiveOutput(program, outputListener)
        val cfg = OutputConfig(
            url = s.fullUrl(),
            width = s.outputWidth,
            height = s.outputHeight,
            fps = s.fps,
            videoBitrate = s.videoBitrate,
            audioSource = s.audioMode.source,
            noiseSuppression = s.noiseSuppression,
            audioDelayMs = s.audioDelayMs,
        )
        _live.value = LiveStatus.CONNECTING
        if (!out.start(cfg, findInput(_selectedInput.value), _micMuted.value)) {
            _live.value = LiveStatus.OFFLINE
            _events.tryEmit("Could not start the encoder or microphone on this phone.")
            return false
        }
        output = out
        lastBytes = 0L
        LiveService.start(app)
        return true
    }

    fun stopLive() {
        userStopped = true
        val out = output
        output = null
        out?.stop()
        _live.value = LiveStatus.OFFLINE
        _liveSince.value = 0L
        _uploadKbps.value = 0
        _netQuality.value = 0
        _audioLevel.value = 0f
        LiveService.stop(app)
    }

    private val outputListener = object : LiveOutput.Listener {
        override fun onConnecting() {
            _live.value = LiveStatus.CONNECTING
        }

        override fun onLive() {
            _live.value = LiveStatus.LIVE
            if (_liveSince.value == 0L) _liveSince.value = SystemClock.elapsedRealtime()
        }

        override fun onReconnecting(reason: String) {
            _live.value = LiveStatus.RECONNECTING
            _events.tryEmit("Internet problem - reconnecting to Facebook…")
        }

        override fun onFailed(reason: String) {
            if (userStopped) return
            main.post {
                stopLive()
                _events.tryEmit("Broadcast stopped: $reason")
            }
        }
    }

    private fun updateOutputStats() {
        val out = output ?: return
        _audioLevel.value = out.audioLevel
        if (_live.value != LiveStatus.LIVE) {
            _uploadKbps.value = 0
            _netQuality.value = if (_live.value == LiveStatus.RECONNECTING) 0 else _netQuality.value
            return
        }
        val bytes = out.bytesSent()
        val delta = bytes - lastBytes
        lastBytes = bytes
        if (delta >= 0) _uploadKbps.value = (delta * 8 / 1000).toInt()
        val trimmed = out.trimBacklog()
        val congested = trimmed || out.hasCongestion()
        out.adaptBitrate(congested)
        cleanSeconds = if (congested) 0 else cleanSeconds + 1
        val ratio = if (out.targetBitrate > 0) out.currentBitrate.toFloat() / out.targetBitrate else 1f
        _netQuality.value = when {
            congested -> 1
            ratio < 0.6f -> 2
            ratio < 0.9f || cleanSeconds < 5 -> 3
            else -> 4
        }
    }

    // =====================================================================
    // Camera sessions (signalling API, called on server threads)
    // =====================================================================

    private val api = SignalServer.Api { path, body, ip ->
        when (path) {
            "join" -> join(body, ip)
            "offer" -> offer(body)
            "status" -> status(body)
            "leave" -> leave(body)
            "screen-join" -> screenJoin(body, ip)
            "screen-offer" -> screenOffer(body)
            "screen-status" -> screenStatus(body)
            "screen-leave" -> screenLeave(body)
            else -> err("unknown")
        }
    }

    private fun join(b: JSONObject, ip: String): JSONObject {
        if (isLockedOut(ip)) return err("locked")
        val code = b.optString("code").trim()
        val expected = _pairing.value?.code
        if (expected == null || code != expected) {
            recordFailedJoin(ip)
            return err("bad_code")
        }
        val clientId = b.optString("clientId").take(64).ifBlank { UUID.randomUUID().toString() }
        val name = b.optString("name").trim().take(24)
        val device = b.optString("device").trim().take(48)
        val wanted = b.optInt("slot", 0)
        val isScreen = b.optString("kind") == "screen"
        // A shared screen goes to the SCREEN slot first; phone cameras to 1..3 first. Either may
        // use the other kind's free slot when its own are taken.
        val preferred = if (isScreen) listOf(SCREEN_SLOT, 1, 2, 3) else listOf(1, 2, 3, SCREEN_SLOT)

        val session: Session = synchronized(sessionLock) {
            val existing = sessions.values.firstOrNull { it.clientId == clientId }
            val slot = existing?.slot
                ?: wanted.takeIf { it in 1 until SLOT_COUNT && sessions[it] == null && (it == SCREEN_SLOT) == isScreen }
                ?: preferred.firstOrNull { sessions[it] == null }
                ?: return err("full")
            val s = Session(slot, clientId, UUID.randomUUID().toString(), SystemClock.elapsedRealtime())
            sessions[slot] = s
            s
        }
        updateSlot(session.slot) {
            it.copy(
                status = if (it.status == SlotStatus.CONNECTED) SlotStatus.RECONNECTING else SlotStatus.CONNECTING,
                name = name.ifBlank { if (isScreen) "Projector" else "Camera ${session.slot}" },
                device = device,
            )
        }
        // Nothing on air yet? Put the first camera that joins on program.
        if (!buses[_programSlot.value].hasSignal(5000) && sessions[_programSlot.value] == null && _programSlot.value != 0) {
            main.post { cut(session.slot) }
        }
        return ok()
            .put("slot", session.slot)
            .put("token", session.token)
            .put("config", cameraConfig())
            .put("configVersion", configVersion.get())
    }

    // ---------------- Projector / big-screen output ----------------

    private fun screenJoin(b: JSONObject, ip: String): JSONObject {
        if (isLockedOut(ip)) return err("locked")
        val code = b.optString("code").trim()
        val expected = _pairing.value?.code
        if (expected == null || code != expected) {
            recordFailedJoin(ip)
            return err("bad_code")
        }
        val old = b.optString("token").take(64)
        if (old.isNotBlank() && viewerSeen.containsKey(old)) {
            viewerSeen[old] = SystemClock.elapsedRealtime()
            return screenInfo(ok().put("token", old))
        }
        if (viewerSeen.size >= MAX_SCREEN_VIEWERS) return err("full")
        val token = UUID.randomUUID().toString()
        viewerSeen[token] = SystemClock.elapsedRealtime()
        _screenViewers.value = viewerSeen.size
        return screenInfo(ok().put("token", token))
    }

    private fun screenOffer(b: JSONObject): JSONObject {
        val token = b.optString("token")
        if (!viewerSeen.containsKey(token)) return err("rejoin")
        val sdp = b.optString("sdp")
        if (sdp.isBlank()) return err("no_sdp")
        viewerSeen[token] = SystemClock.elapsedRealtime()
        val bitrate = (_settings.value.quality.videoBitrate * 1.3f).toInt().coerceIn(2_000_000, 12_000_000)
        val answer = hub.handleViewerOffer(token, sdp, program.monitor, bitrate) ?: return err("negotiation_failed")
        return ok().put("sdp", answer)
    }

    private fun screenStatus(b: JSONObject): JSONObject {
        val token = b.optString("token")
        if (!viewerSeen.containsKey(token)) return err("rejoin")
        viewerSeen[token] = SystemClock.elapsedRealtime()
        return screenInfo(ok())
    }

    private fun screenLeave(b: JSONObject): JSONObject {
        val token = b.optString("token")
        if (viewerSeen.remove(token) != null) {
            hub.closeViewer(token)
            _screenViewers.value = viewerSeen.size
        }
        return ok()
    }

    private fun screenInfo(o: JSONObject): JSONObject = o
        .put("live", _live.value == LiveStatus.LIVE || _live.value == LiveStatus.RECONNECTING)
        .put("portrait", _settings.value.portrait)
        .put("camera", _slots.value.getOrNull(_programSlot.value)?.label ?: "")

    private fun checkScreenViewers() {
        val now = SystemClock.elapsedRealtime()
        var changed = false
        for ((token, seen) in viewerSeen.entries.toList()) {
            if (now - seen > SCREEN_TIMEOUT_MS) {
                viewerSeen.remove(token)
                hub.closeViewer(token)
                changed = true
            }
        }
        if (changed) _screenViewers.value = viewerSeen.size
    }

    private fun offer(b: JSONObject): JSONObject {
        val s = sessionByToken(b.optString("token")) ?: return err("rejoin")
        val sdp = b.optString("sdp")
        if (sdp.isBlank()) return err("no_sdp")
        s.lastSeen = SystemClock.elapsedRealtime()
        updateSlot(s.slot) { it.copy(status = SlotStatus.CONNECTING) }
        val answer = hub.handleOffer(s.slot, sdp, _settings.value.cameraBitrate) ?: return err("negotiation_failed")
        return ok().put("sdp", answer)
    }

    private fun status(b: JSONObject): JSONObject {
        val s = sessionByToken(b.optString("token")) ?: return err("rejoin")
        s.lastSeen = SystemClock.elapsedRealtime()
        updateSlot(s.slot) {
            it.copy(
                battery = if (b.has("battery") && !b.isNull("battery")) b.optInt("battery") else null,
                charging = b.optBoolean("charging", false),
                kbps = b.optInt("kbps", 0),
                fps = b.optInt("fps", 0),
                width = b.optInt("width", 0),
                height = b.optInt("height", 0),
                facing = b.optString("facing", ""),
                torch = b.optBoolean("torch", false),
                status = if (it.status == SlotStatus.RECONNECTING && buses[s.slot].hasSignal()) SlotStatus.CONNECTED else it.status,
            )
        }
        val commands = JSONArray()
        while (true) {
            val c = s.commands.poll() ?: break
            commands.put(c)
        }
        return ok()
            .put("tally", tallyFor(s.slot))
            .put("configVersion", configVersion.get())
            .put("config", cameraConfig())
            .put("commands", commands)
            .put("live", _live.value == LiveStatus.LIVE)
    }

    private fun leave(b: JSONObject): JSONObject {
        val s = sessionByToken(b.optString("token")) ?: return ok()
        synchronized(sessionLock) { sessions.remove(s.slot) }
        hub.closePeer(s.slot)
        updateSlot(s.slot) { CameraSlot(s.slot) }
        return ok()
    }

    private fun tallyFor(slot: Int): String = when {
        _programSlot.value != slot -> "off"
        _live.value == LiveStatus.LIVE || _live.value == LiveStatus.RECONNECTING -> "live"
        else -> "program"
    }

    private fun cameraConfig(): JSONObject {
        val s = _settings.value
        return JSONObject()
            .put("width", s.quality.width)
            .put("height", s.quality.height)
            .put("fps", s.fps)
            .put("maxBitrate", s.cameraBitrate)
            .put("portrait", s.portrait)
    }

    private fun sessionByToken(token: String): Session? =
        if (token.isBlank()) null else sessions.values.firstOrNull { it.token == token }

    private fun onPeerState(slot: Int, state: PeerConnection.PeerConnectionState) {
        // Called on the WebRTC thread: only update state here, never close peers.
        when (state) {
            PeerConnection.PeerConnectionState.CONNECTED ->
                updateSlot(slot) { it.copy(status = SlotStatus.CONNECTED) }
            PeerConnection.PeerConnectionState.DISCONNECTED,
            PeerConnection.PeerConnectionState.FAILED ->
                if (sessions[slot] != null) updateSlot(slot) { it.copy(status = SlotStatus.RECONNECTING) }
            else -> {}
        }
    }

    private fun healthCheck() {
        checkScreenViewers()
        val now = SystemClock.elapsedRealtime()
        for ((slot, s) in sessions.entries.toList()) {
            val silentFor = now - s.lastSeen
            if (silentFor > SESSION_TIMEOUT_MS) {
                synchronized(sessionLock) {
                    if (sessions[slot] === s) sessions.remove(slot)
                }
                hub.closePeer(slot)
                updateSlot(slot) { CameraSlot(slot) }
                _events.tryEmit("Camera $slot disconnected.")
            } else if (silentFor > HEARTBEAT_LOST_MS) {
                updateSlot(slot) { if (it.status == SlotStatus.CONNECTED) it.copy(status = SlotStatus.RECONNECTING) else it }
            }
        }
    }

    private fun updateSlot(slot: Int, transform: (CameraSlot) -> CameraSlot) {
        _slots.update { list -> list.mapIndexed { i, c -> if (i == slot) transform(c) else c } }
    }

    private fun isLockedOut(ip: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val list = failedJoins[ip] ?: return false
        synchronized(list) {
            list.removeAll { now - it > 60_000 }
            return list.size >= 8
        }
    }

    private fun recordFailedJoin(ip: String) {
        val list = failedJoins.getOrPut(ip) { mutableListOf() }
        synchronized(list) { list.add(SystemClock.elapsedRealtime()) }
    }

    private fun ok() = JSONObject().put("ok", true)
    private fun err(code: String) = JSONObject().put("ok", false).put("error", code)

    companion object {
        private const val TAG = "DirectorEngine"
        const val SLOT_COUNT = 5
        private const val BASE_PORT = 8443
        private const val HEARTBEAT_LOST_MS = 5_000L
        private const val SESSION_TIMEOUT_MS = 90_000L
        private const val SCREEN_TIMEOUT_MS = 20_000L
        private const val MAX_SCREEN_VIEWERS = 4
    }
}
