package io.github.oluengo.mimamori.live

import android.content.Context
import android.os.SystemClock
import io.github.oluengo.mimamori.Pairing
import io.github.oluengo.mimamori.clips.Recorder
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.randomBytes
import io.github.oluengo.mimamori.tor.OnionControl
import io.github.oluengo.mimamori.tor.OnionServer
import io.github.oluengo.mimamori.tor.OnionVideo
import org.webrtc.CapturerObserver
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import org.webrtc.RtpParameters
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Sends the camera to each approved viewer. The camera is open while somebody watches or it keeps watch.
 * Use it from the main thread; call [tick] every couple of seconds.
 */
class CameraStreamer(
    private val context: Context,
    /** Viewer, session, message type, data. */
    private val send: (String, String, String, String) -> Unit,
    private val onChange: (watching: Int, cameraError: Boolean) -> Unit,
    /** Every frame, on the camera thread. */
    private val onFrame: (VideoFrame) -> Unit,
    /** Whether it uses its night exposure. */
    private val onNight: (Boolean) -> Unit,
    /** Before the camera closes, once no more frames come. */
    private val onClosing: () -> Unit,
    private val onControl: (viewer: String, ControlChannel) -> Unit,
    private val onControlOpen: (viewer: String) -> Unit,
    private val onOrder: (viewer: String, String) -> Unit,
    private val onLeft: (viewer: String) -> Unit,
) {
    private class Session(val viewer: String, val nonce: String) {
        var connection: PeerConnection? = null
        var sender: RtpSender? = null
        var offer: String? = null

        /** Instead of a connection, for who comes through Tor. */
        var video: OnionVideo? = null
        var answered = false
        var connected = false
        var since = SystemClock.elapsedRealtime()
    }

    val egl: EglBase = EglBase.create()
    private val factory = WebRtc.factory(context, egl)
    private val source = factory.createVideoSource(false)
    private val track = factory.createVideoTrack("camera", source)
    private val sessions = mutableMapOf<String, Session>()
    private val ended = ArrayDeque<String>()
    private val onionVideos = CopyOnWriteArrayList<OnionVideo>()
    private var camera: PhoneCamera? = null
    private var torch = false
    private var night = Night.AUTO
    private var helper: SurfaceTextureHelper? = null
    private var cameraError = false
    private var keepOpen = false
    private var lines = 720

    /** [open]: also while nobody watches. */
    fun need(open: Boolean, lines: Int) {
        val changed = lines != this.lines
        keepOpen = open
        this.lines = lines
        if (changed) {
            closeCamera()
            sessions.values.forEach(::limit)
        }
        if (!isNeeded()) closeCamera() else if (camera == null) openCamera()
        report()
    }

    /** Without video the connection stays, for the controls. */
    fun video(viewer: String, on: Boolean) {
        sessions[viewer]?.video?.let {
            if (on && !it.active) it.key()
            it.active = on
        }
        val sender = sessions[viewer]?.sender ?: return
        sender.parameters = sender.parameters.apply { encodings.forEach { it.active = on } }
    }

    fun light(torch: Boolean, night: Night) {
        this.torch = torch
        this.night = night
        camera?.light(torch, night)
    }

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
        if (camera == null) openCamera()
        session.sender = connection.addTransceiver(
            track,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY),
        ).sender
        limit(session)
        connection.createDataChannel("control", DataChannel.Init())?.let { channel ->
            fun ifCurrent(action: () -> Unit) = WebRtc.onMain { if (session.isCurrent()) action() }
            onControl(
                viewer,
                DataControl(channel, { ifCurrent { onControlOpen(viewer) } }, { ifCurrent { onOrder(viewer, it) } }, {}),
            )
        }
        connection.createOffer(
            SdpResult(onCreated = { if (session.isCurrent()) connection.setLocalDescription(SdpResult(), it) }),
            org.webrtc.MediaConstraints(),
        )
        report()
    }

    /** An approved viewer that came through Tor, with its connection already open. */
    fun start(viewer: String, connection: OnionServer.Connection) {
        sessions[viewer]?.let(::end)
        if (sessions.size >= MAX_VIEWERS) return connection.close()
        val session = Session(viewer, randomBytes(16).hex())
        val video = OnionVideo(egl.eglBaseContext) { connection.send(it, first = true) }
        session.video = video
        session.connected = true
        sessions[viewer] = session
        limit(session)
        onionVideos += video
        if (camera == null) openCamera()
        connection.onText = { text ->
            when {
                text.startsWith(ACKNOWLEDGED) -> text.substring(ACKNOWLEDGED.length).trimEnd('}').toIntOrNull()?.let(video::arrived)
                text == KEY -> video.key()
                else -> WebRtc.onMain { if (session.isCurrent()) onOrder(viewer, text) }
            }
        }
        connection.onClosed = { if (session.isCurrent()) end(session) }
        onControl(viewer, OnionControl(connection))
        connection.say("READY")
        onControlOpen(viewer)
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
        if (cameraError && isNeeded()) {
            closeCamera()
            openCamera()
        }
    }

    /** Hangs up and closes the camera. */
    fun stopAll() {
        keepOpen = false
        sessions.values.toList().forEach(::end)
        closeCamera()
    }

    /** After [stopAll], and once nothing uses its frames. */
    fun release() {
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
        session.video?.let {
            onionVideos -= it
            it.release()
        }
        onLeft(session.viewer)
        session.connection?.dispose()
        session.connection = null
        if (!isNeeded()) closeCamera()
        report()
    }

    private fun isNeeded() = keepOpen || sessions.isNotEmpty()

    private fun width() = if (lines == 480) 640 else lines * 16 / 9

    private fun limit(session: Session) {
        session.video?.lines = lines
        val sender = session.sender ?: return
        sender.parameters = sender.parameters.apply {
            encodings.forEach { it.maxBitrateBps = Recorder.bitrate(lines) }
            // On a slow connection, fewer frames rather than a blurry picture.
            degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
        }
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
        var texture: SurfaceTextureHelper? = null
        try {
            texture = SurfaceTextureHelper.create("camera", egl.eglBaseContext)
            var opening: PhoneCamera? = null
            opening = PhoneCamera(
                context, texture, frames, width(), lines, FPS,
                onFailure = { WebRtc.onMain { if (camera != null && camera === opening) failed() } },
                onNight = { on -> WebRtc.onMain { if (camera === opening) onNight(on) } },
            )
            opening.light(torch, night)
            opening.start()
            camera = opening
            helper = texture
        } catch (e: Exception) {
            android.util.Log.w("Mimamori", "Cannot open the camera", e)
            texture?.dispose()
            failed()
        }
    }

    private fun closeCamera() {
        camera?.stop()
        if (camera != null) {
            onionVideos.forEach { it.flush() }
            onClosing()
            onNight(false)
        }
        camera = null
        helper?.dispose()
        helper = null
        cameraError = false
    }

    private fun failed() {
        cameraError = true
        report()
    }

    private val frames = object : CapturerObserver {
        private val video = source.capturerObserver
        override fun onCapturerStarted(success: Boolean) = video.onCapturerStarted(success)
        override fun onCapturerStopped() = video.onCapturerStopped()
        override fun onFrameCaptured(frame: VideoFrame) {
            // Recordings do not depend on how well the video reaches the viewers.
            onFrame(frame)
            onionVideos.forEach { it.onFrame(frame) }
            video.onFrameCaptured(frame)
        }
    }

    private companion object {
        const val FPS = 15
        const val MAX_VIEWERS = 4
        const val TIMEOUT = 20_000L
        const val ACKNOWLEDGED = """{"t":"ack","n":"""
        const val KEY = """{"t":"key"}"""
    }
}
