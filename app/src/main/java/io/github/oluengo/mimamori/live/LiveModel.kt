package io.github.oluengo.mimamori.live

import android.app.Application
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.oluengo.mimamori.Message
import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.Pairing
import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Relay
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.randomBytes
import io.github.oluengo.mimamori.nostr.unhex
import io.github.oluengo.mimamori.tor.OnionLive
import io.github.oluengo.mimamori.tor.Tor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.RtpTransceiver
import org.webrtc.SessionDescription
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

data class LiveState(
    val live: Boolean = false,
    val denied: Boolean = false,
    val relayDown: Boolean = false,
    val refused: String? = null,
    /** It has been trying for a while. */
    val slow: Boolean = false,
    /** The camera answers, whether or not its video gets here. */
    val answered: Boolean = false,
    /** 720 for 720p. */
    val lines: Int = 0,
    val delayMs: Int? = null,
    /** Through Tor: slower to begin, and there is no relay in between. */
    val tor: Boolean = false,
)

/** Viewer side of the live view. It reconnects by itself while the screen is open. */
class LiveModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val privateKey = store.privateKey(Mode.VIEWER)
    private val publicKey = Keys.publicKey(privateKey)
    val egl: EglBase = EglBase.create()
    private val factory = WebRtc.factory(app, egl)
    val remote = RemoteCamera(app)

    private var camera: Peer? = null
    private var relay: Relay? = null
    private var ticker: Job? = null
    private var connection: PeerConnection? = null
    private var onion: OnionLive? = null
    private var tor = false
    private var nonce = ""
    private var answer: String? = null
    private var answered = false
    private var wasLive = false
    private var visible = true
    private var shownAt = 0L
    private var openedAt = 0L
    private var attemptAt = 0L
    private var askedAt = 0L
    @Volatile private var frameAt = 0L
    @Volatile private var frameLines = 0

    /** Where the picture is drawn; the screen sets it. */
    @Volatile var screen: VideoSink? = null

    private val _state = MutableStateFlow(LiveState())
    val state = _state.asStateFlow()

    fun start(to: Peer) {
        if (ticker != null) return
        camera = to
        tor = Tor.isOnion(to.relay)
        remote.use(to.pubkey)
        openedAt = now()
        answered = false
        _state.value = LiveState(tor = tor)
        newAttempt()
        if (tor) Tor.use(this) else relay = Relay(
            url = to.relay,
            privateKey = privateKey,
            filter = Pairing.filter(publicKey),
            onConnected = { up ->
                _state.update { it.copy(relayDown = !up, refused = null) }
                if (up && !_state.value.live) ask()
            },
            onResult = { _, accepted, reason -> _state.update { it.copy(refused = reason.takeIf { !accepted }) } },
            onEvent = ::receive,
        ).also { it.open() }
        ticker = viewModelScope.launch {
            while (true) {
                delay(1000)
                tick()
            }
        }
    }

    /** Off screen, the camera only sends its state: several cameras do not use data for nothing. */
    fun show(on: Boolean) {
        if (on == visible) return
        visible = on
        shownAt = now()
        remote.video(on)
    }

    fun stop() {
        if (ticker == null) return
        send(Pairing.LIVE_STOP)
        ticker?.cancel()
        ticker = null
        if (tor) Tor.leave(this)
        relay?.close()
        relay = null
        hangUp()
        _state.value = LiveState()
    }

    private fun tick() {
        val now = now()
        if (_state.value.denied) return
        val timeout = if (tor) TOR_FRAME_TIMEOUT else FRAME_TIMEOUT
        val talking = remote.heardAt != 0L && now - remote.heardAt < timeout
        val seeing = frameAt != 0L && now - frameAt < timeout
        // Off screen there is no video, and just after coming back it is on its way.
        val live = if (visible) seeing || (talking && wasLive && now - shownAt < timeout) else talking
        if (live) wasLive = true
        if (live) openedAt = now
        if (connection != null) answered = true
        _state.update { it.copy(live = live, lines = frameLines, slow = now - openedAt > if (tor) 60_000 else 12_000, answered = answered) }
        when {
            live -> measureDelay()
            // The picture stopped, or this attempt went nowhere: begin again.
            wasLive || now - attemptAt > if (tor) TOR_ATTEMPT_TIMEOUT else ATTEMPT_TIMEOUT -> {
                send(Pairing.LIVE_STOP)
                newAttempt()
                ask()
            }
            now - askedAt > 4000 -> ask()
        }
    }

    private fun newAttempt() {
        hangUp()
        nonce = randomBytes(16).hex()
        attemptAt = now()
    }

    private fun hangUp() {
        remote.detach()
        connection?.dispose()
        connection = null
        onion?.close()
        onion = null
        answer = null
        frameAt = 0
        wasLive = false
    }

    private fun ask() {
        askedAt = now()
        if (tor) knock() else send(Pairing.LIVE_START)
    }

    /** Tries the camera's door in Tor, if it is not already trying. */
    private fun knock() {
        val to = camera ?: return
        if (onion != null || !Tor.ready.value) return
        Tor.note(R.string.tor_searching)
        lateinit var next: OnionLive
        fun ifCurrent(action: () -> Unit) {
            if (onion === next) action()
        }
        next = OnionLive(
            to.relay, privateKey, egl.eglBaseContext,
            onReady = {
                ifCurrent {
                    answered = true
                    remote.attach(next)
                }
            },
            onDenied = {
                ifCurrent {
                    hangUp()
                    _state.value = LiveState(denied = true, tor = true)
                }
            },
            // The next attempt comes with the clock.
            onClosed = { ifCurrent(::hangUp) },
            onFrame = ::draw,
        )
        onion = next
    }

    private fun send(type: String, data: String = "") {
        val to = camera ?: return
        relay?.publish(Pairing.seal(privateKey, to.pubkey.unhex(), Message(type, nonce, Build.MODEL, data)))
    }

    private fun receive(event: Event) {
        if (event.pubkey != camera?.pubkey) return
        val message = Pairing.open(event, privateKey)?.takeIf { it.nonce == nonce } ?: return
        when (message.type) {
            Pairing.LIVE_OFFER -> accept(message.data)
            Pairing.LIVE_DENIED -> {
                hangUp()
                _state.update { LiveState(denied = true) }
            }
        }
    }

    private fun accept(offer: String) {
        if (connection != null) {
            // The camera did not get the answer: send it again.
            answer?.let { send(Pairing.LIVE_ANSWER, it) }
            return
        }
        val session = nonce
        val observer = object : ConnectionObserver() {
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) WebRtc.onMain {
                    val sdp = connection?.takeIf { session == nonce }?.localDescription?.description?.let(WebRtc::addresses)
                    if (sdp != null && answer == null) {
                        answer = sdp
                        send(Pairing.LIVE_ANSWER, sdp)
                    }
                }
            }

            override fun onDataChannel(channel: DataChannel) = WebRtc.onMain {
                if (session == nonce && connection != null) remote.attach(channel) else channel.dispose()
            }

            override fun onTrack(transceiver: RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.addSink(::draw)
            }
        }
        val next = factory.createPeerConnection(WebRtc.configuration(), observer) ?: return
        connection = next
        fun ifCurrent(action: () -> Unit) {
            if (connection === next) action()
        }
        next.setRemoteDescription(
            SdpResult(onSet = {
                ifCurrent {
                    next.createAnswer(
                        SdpResult(onCreated = { ifCurrent { next.setLocalDescription(SdpResult(), it) } }),
                        MediaConstraints(),
                    )
                }
            }),
            SessionDescription(SessionDescription.Type.OFFER, offer),
        )
    }

    private fun draw(frame: VideoFrame) {
        frameLines = minOf(frame.rotatedWidth, frame.rotatedHeight)
        frameAt = now()
        screen?.onFrame(frame)
    }

    private fun measureDelay() {
        connection?.getStats { report ->
            val pair = report.statsMap.values.filter { it.type == "candidate-pair" && it.members["nominated"] == true }
                .maxByOrNull { (it.members["bytesReceived"] as? Number)?.toDouble() ?: 0.0 }
            val seconds = (pair?.members?.get("currentRoundTripTime") as? Number)?.toDouble()
            _state.update { it.copy(delayMs = seconds?.let { value -> (value * 1000).toInt() }) }
        }
    }

    private fun now() = SystemClock.elapsedRealtime()

    override fun onCleared() {
        stop()
        remote.release()
        factory.dispose()
        egl.release()
    }

    private companion object {
        const val FRAME_TIMEOUT = 6000L
        const val ATTEMPT_TIMEOUT = 20_000L
        const val TOR_FRAME_TIMEOUT = 12_000L
        const val TOR_ATTEMPT_TIMEOUT = 75_000L
    }
}
