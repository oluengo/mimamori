package io.github.oluengo.mimamori.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.VisibleForTesting
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/** Shared WebRTC pieces. No STUN or TURN: the phones reach each other over Tailscale or the local network. */
object WebRtc {
    private val main = Handler(Looper.getMainLooper())
    private var initialized = false

    /** For the device tests: offer only the Tailscale address, as when the phones are far apart. */
    @VisibleForTesting var onlyTailscale = false

    fun addresses(sdp: String): String = if (!onlyTailscale) sdp else {
        sdp.lines().filter { !it.startsWith("a=candidate") || " 100." in it }.joinToString("\r\n")
    }

    fun onMain(action: () -> Unit) {
        main.post(action)
    }

    fun factory(context: Context, egl: EglBase): PeerConnectionFactory {
        if (!initialized) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
            )
            initialized = true
        }
        return PeerConnectionFactory.builder()
            // Its network monitor ties each socket to one network. Tailscale does not let apps go
            // around it, so that failed and its address was never offered.
            .setOptions(PeerConnectionFactory.Options().apply { disableNetworkMonitor = true })
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    fun configuration() = PeerConnection.RTCConfiguration(emptyList()).apply {
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
    }
}

/** All the callbacks, empty. They arrive on a WebRTC thread. */
open class ConnectionObserver : PeerConnection.Observer {
    override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
    override fun onIceCandidate(candidate: IceCandidate) = Unit
    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
    override fun onAddStream(stream: MediaStream) = Unit
    override fun onRemoveStream(stream: MediaStream) = Unit
    override fun onDataChannel(channel: DataChannel) = Unit
    override fun onRenegotiationNeeded() = Unit
    override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
}

/** Reports the result on the main thread; errors are left to the session timeouts. */
class SdpResult(
    private val onCreated: (SessionDescription) -> Unit = {},
    private val onSet: () -> Unit = {},
) : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) = WebRtc.onMain { onCreated(description) }
    override fun onSetSuccess() = WebRtc.onMain(onSet)
    override fun onCreateFailure(error: String?) {
        android.util.Log.w("Mimamori", "SDP create: $error")
    }
    override fun onSetFailure(error: String?) {
        android.util.Log.w("Mimamori", "SDP set: $error")
    }
}
