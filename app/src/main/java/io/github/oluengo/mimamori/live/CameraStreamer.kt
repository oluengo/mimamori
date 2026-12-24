package io.github.oluengo.mimamori.live

import android.content.Context
import android.os.SystemClock
import io.github.oluengo.mimamori.Pairing
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import org.webrtc.RtpParameters
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper

/**
 * Sends the camera to each approved viewer. The camera is only open while somebody watches.
 * Use it from the main thread; call [tick] every couple of seconds.
 */
class CameraStreamer(
    private val context: Context,
    /** Viewer, session, message type, data. */
    private val send: (String, String, String, String) -> Unit,
    private val onChange: (watching: Int, cameraError: Boolean) -> Unit,
) {
    private class Session(val viewer: String, val nonce: String) {
        var connection: PeerConnection? = null
        var offer: String? = null
        var answered = false
        var connected = false
        var since = SystemClock.elapsedRealtime()
    }

    private val egl = EglBase.create()
    private val factory = WebRtc.factory(context, egl)
    private val source = factory.createVideoSource(false)
    private val track = factory.createVideoTrack("camera", source)
    private val sessions = mutableMapOf<String, Session>()
    private val ended = ArrayDeque<String>()
    private var capturer: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null
    private var cameraError = false

    fun start(viewer: String, nonce: String) {
        if (nonce in ended) return
        sessions[viewer]?.let { current ->
            if (current.nonce == nonce) {
                // The viewer did not get the offer: send it again.
                if (!current.answered) current.offer?.let { send(viewer, nonce, Pairing.LIVE_OFFER, it) }
                return
            }
            end(current)
        }
        if (sessions.size >= MAX_VIEWERS) return
        val session = Session(viewer, nonce)
        val connection = factory.createPeerConnection(WebRtc.configuration(), observer(session)) ?: return
        session.connection = connection
        sessions[viewer] = session
        if (capturer == null) openCamera()
        val sender = connection.addTransceiver(
            track,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY),
        ).sender
        sender.parameters = sender.parameters.apply {
            encodings.forEach { it.maxBitrateBps = MAX_BITRATE }
            // On a slow connection, fewer frames rather than a blurry picture.
            degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
        }
        connection.createOffer(
            SdpResult(onCreated = { if (session.isCurrent()) connection.setLocalDescription(SdpResult(), it) }),
            org.webrtc.MediaConstraints(),
        )
        report()
    }

    fun answer(viewer: String, nonce: String, sdp: String) {
        val session = sessions[viewer]?.takeIf { it.nonce == nonce && !it.answered } ?: return
        session.answered = true
        session.connection?.setRemoteDescription(SdpResult(), SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    fun stop(viewer: String, nonce: String) {
        sessions[viewer]?.takeIf { it.nonce == nonce }?.let(::end)
    }

    /** Drops lost or removed viewers and reopens the camera if another app took it. */
    fun tick(allowed: Set<String>) {
        val now = SystemClock.elapsedRealtime()
        sessions.values.toList()
            .filter { it.viewer !in allowed || (!it.connected && now - it.since > TIMEOUT) }
            .forEach(::end)
        if (cameraError && sessions.isNotEmpty()) {
            closeCamera()
            openCamera()
        }
    }

    fun release() {
        sessions.values.toList().forEach(::end)
        closeCamera()
        track.dispose()
        source.dispose()
        factory.dispose()
        egl.release()
    }

    private fun Session.isCurrent() = sessions[viewer] === this

    private fun end(session: Session) {
        sessions.remove(session.viewer)
        ended += session.nonce
        if (ended.size > 50) ended.removeFirst()
        session.connection?.dispose()
        session.connection = null
        if (sessions.isEmpty()) closeCamera()
        report()
    }

    private fun report() = onChange(sessions.values.count { it.connected }, cameraError)

    private fun observer(session: Session) = object : ConnectionObserver() {
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            // The offer travels with all its addresses inside, in one message.
            if (state == PeerConnection.IceGatheringState.COMPLETE) WebRtc.onMain {
                val sdp = session.connection?.localDescription?.description?.let(WebRtc::addresses)
                if (session.isCurrent() && sdp != null && session.offer == null) {
                    session.offer = sdp
                    send(session.viewer, session.nonce, Pairing.LIVE_OFFER, sdp)
                }
            }
        }

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = WebRtc.onMain {
            if (!session.isCurrent()) return@onMain
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> session.connected = true
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    session.connected = false
                    session.since = SystemClock.elapsedRealtime()
                }
                PeerConnection.IceConnectionState.FAILED -> return@onMain end(session)
                else -> return@onMain
            }
            report()
        }
    }

    private fun openCamera() {
        cameraError = false
        runCatching {
            val enumerator = Camera2Enumerator(context)
            val name = enumerator.deviceNames.firstOrNull(enumerator::isBackFacing) ?: enumerator.deviceNames.first()
            val texture = SurfaceTextureHelper.create("camera", egl.eglBaseContext).also { helper = it }
            capturer = enumerator.createCapturer(name, cameraEvents).also {
                it.initialize(texture, context, source.capturerObserver)
                it.startCapture(WIDTH, HEIGHT, FPS)
            }
        }.onFailure { failed() }
    }

    private fun closeCamera() {
        capturer?.let {
            runCatching { it.stopCapture() }
            it.dispose()
        }
        capturer = null
        helper?.dispose()
        helper = null
        cameraError = false
    }

    private fun failed() {
        cameraError = true
        report()
    }

    private val cameraEvents = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(error: String?) = WebRtc.onMain { if (capturer != null) failed() }
        override fun onCameraDisconnected() = WebRtc.onMain { if (capturer != null) failed() }
        override fun onCameraFreezed(error: String?) = WebRtc.onMain { if (capturer != null) failed() }
        override fun onCameraOpening(name: String?) = Unit
        override fun onFirstFrameAvailable() = Unit
        override fun onCameraClosed() = Unit
    }

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val FPS = 15
        const val MAX_BITRATE = 2_500_000
        const val MAX_VIEWERS = 4
        const val TIMEOUT = 20_000L
    }
}
