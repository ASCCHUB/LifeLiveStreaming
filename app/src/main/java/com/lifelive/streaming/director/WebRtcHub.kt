package com.lifelive.streaming.director

import android.content.Context
import android.util.Log
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoTrack
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Receives the camera phones' video over WebRTC (local Wi-Fi only, no internet / STUN needed)
 * and feeds each one into its slot's [FrameBus]. Also runs the director phone's own camera
 * as slot 0.
 */
class WebRtcHub(
    context: Context,
    private val egl: EglBase,
    private val buses: Array<FrameBus>,
    private val onPeerState: (slot: Int, state: PeerConnection.PeerConnectionState) -> Unit,
) {
    private val appContext = context.applicationContext
    private val factory: PeerConnectionFactory
    private val peers = ConcurrentHashMap<Int, Peer>()
    private val slotLocks = Array(buses.size) { Any() }

    private class Peer(val pc: PeerConnection) {
        @Volatile
        var track: VideoTrack? = null
    }

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .createPeerConnectionFactory()
    }

    /**
     * Handle an SDP offer from camera [slot] and return the complete SDP answer (with all
     * local ICE candidates), or null on failure. Blocking - call from a worker thread.
     * [maxBitrateBps] is the camera's target bitrate; the answer tells the phone to start near it.
     */
    fun handleOffer(slot: Int, offerSdp: String, maxBitrateBps: Int): String? = synchronized(slotLocks[slot]) {
        closePeerLocked(slot)
        val bus = buses[slot]
        val gathered = CountDownLatch(1)
        val peerRef = AtomicReference<Peer?>(null)

        val observer = object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {
                if (newState == PeerConnection.IceGatheringState.COMPLETE) gathered.countDown()
            }
            override fun onIceCandidate(candidate: IceCandidate?) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(dataChannel: DataChannel?) {}
            override fun onRenegotiationNeeded() {}

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track() as? VideoTrack ?: return
                val peer = peerRef.get() ?: return
                peer.track = track
                track.setEnabled(true)
                track.addSink(bus)
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                val peer = peerRef.get() ?: return
                if (newState != null && peers[slot] === peer) onPeerState(slot, newState)
            }
        }

        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val pc = factory.createPeerConnection(config, observer) ?: return@synchronized null
        val peer = Peer(pc)
        peerRef.set(peer)
        peers[slot] = peer

        val offer = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        if (!awaitSet { pc.setRemoteDescription(it, offer) }) {
            Log.w(TAG, "setRemoteDescription failed for slot $slot")
            closePeerLocked(slot)
            return@synchronized null
        }
        val answer = awaitCreate { pc.createAnswer(it, MediaConstraints()) }
        if (answer == null || !awaitSet { pc.setLocalDescription(it, answer) }) {
            Log.w(TAG, "answer failed for slot $slot")
            closePeerLocked(slot)
            return@synchronized null
        }
        // Wait for host candidates (local network -> this is fast, usually < 200 ms).
        gathered.await(3, TimeUnit.SECONDS)
        pc.localDescription?.description?.let { SdpTuning.withBitrateHints(it, maxBitrateBps) }
    }

    fun closePeer(slot: Int) {
        synchronized(slotLocks[slot]) { closePeerLocked(slot) }
    }

    private fun closePeerLocked(slot: Int) {
        val peer = peers.remove(slot) ?: return
        try { peer.track?.removeSink(buses[slot]) } catch (_: Throwable) {}
        peer.track = null
        try { peer.pc.dispose() } catch (t: Throwable) { Log.w(TAG, "dispose failed", t) }
    }

    fun closeAll() {
        for (slot in buses.indices) if (slot != 0) closePeer(slot)
    }

    // ---------------- Director phone's own camera (slot 0) ----------------

    private var localCapturer: CameraVideoCapturer? = null
    private var localSource: org.webrtc.VideoSource? = null
    private var localTrack: VideoTrack? = null
    private var localHelper: SurfaceTextureHelper? = null

    @Synchronized
    fun startLocalCamera(front: Boolean, width: Int, height: Int, fps: Int): Boolean {
        stopLocalCamera()
        return try {
            val enumerator = Camera2Enumerator(appContext)
            val names = enumerator.deviceNames
            val name = names.firstOrNull { enumerator.isFrontFacing(it) == front } ?: names.firstOrNull()
                ?: return false
            val capturer = enumerator.createCapturer(name, null)
            val helper = SurfaceTextureHelper.create("DirectorCam", egl.eglBaseContext)
            val source = factory.createVideoSource(false)
            capturer.initialize(helper, appContext, source.capturerObserver)
            capturer.startCapture(width, height, fps)
            val track = factory.createVideoTrack("director-cam", source)
            track.addSink(buses[0])
            localCapturer = capturer
            localHelper = helper
            localSource = source
            localTrack = track
            true
        } catch (t: Throwable) {
            Log.e(TAG, "local camera failed", t)
            stopLocalCamera()
            false
        }
    }

    @Synchronized
    fun switchLocalCamera() {
        try { localCapturer?.switchCamera(null) } catch (_: Throwable) {}
    }

    @Synchronized
    fun stopLocalCamera() {
        try { localTrack?.removeSink(buses[0]) } catch (_: Throwable) {}
        try { localCapturer?.stopCapture() } catch (_: Throwable) {}
        try { localCapturer?.dispose() } catch (_: Throwable) {}
        try { localTrack?.dispose() } catch (_: Throwable) {}
        try { localSource?.dispose() } catch (_: Throwable) {}
        try { localHelper?.dispose() } catch (_: Throwable) {}
        localCapturer = null
        localTrack = null
        localSource = null
        localHelper = null
    }

    val isLocalCameraOn: Boolean get() = localTrack != null

    // ---------------- helpers ----------------

    private fun awaitSet(block: (SdpObserver) -> Unit): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        block(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onSetSuccess() { ok.set(true); latch.countDown() }
            override fun onCreateFailure(error: String?) { latch.countDown() }
            override fun onSetFailure(error: String?) { Log.w(TAG, "set failed: $error"); latch.countDown() }
        })
        latch.await(5, TimeUnit.SECONDS)
        return ok.get()
    }

    private fun awaitCreate(block: (SdpObserver) -> Unit): SessionDescription? {
        val latch = CountDownLatch(1)
        val result = AtomicReference<SessionDescription?>(null)
        block(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) { result.set(sdp); latch.countDown() }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) { Log.w(TAG, "create failed: $error"); latch.countDown() }
            override fun onSetFailure(error: String?) {}
        })
        latch.await(5, TimeUnit.SECONDS)
        return result.get()
    }

    companion object {
        private const val TAG = "WebRtcHub"
    }
}
