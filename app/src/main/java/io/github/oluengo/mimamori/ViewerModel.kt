package io.github.oluengo.mimamori

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.Relay
import io.github.oluengo.mimamori.nostr.RelayAddress
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.randomBytes
import io.github.oluengo.mimamori.nostr.unhex
import io.github.oluengo.mimamori.tor.Tor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ScanError { BAD_CODE, NO_RELAY, REJECTED }

sealed interface ViewerState {
    data class Scan(val error: ScanError? = null) : ViewerState
    data class Waiting(val code: String, val relayDown: Boolean = false, val refused: String? = null, val tor: Boolean = false) : ViewerState
    data class Linked(val cameras: List<Peer>) : ViewerState
}

/** Viewer side of pairing. */
class ViewerModel(app: Application) : AndroidViewModel(app) {
    private class Attempt(val camera: ByteArray, val relayUrl: String, val nonce: String)

    private val store = Store(app)
    private val privateKey = store.privateKey(Mode.VIEWER)
    private val publicKey = Keys.publicKey(privateKey)
    private var relay: Relay? = null
    private var attempt: Attempt? = null
    private var repeater: Job? = null

    private val _state = MutableStateFlow(initialState())
    val state = _state.asStateFlow()

    init {
        // The cameras may have changed.
        viewModelScope.launch { state.collect { ViewerService.update(app) } }
    }

    /** [text] is what the QR says, or what was pasted. */
    fun connect(text: String) {
        if (attempt != null) return
        val profile = Nip19.parse(text)
        val url = profile?.relays?.firstOrNull(RelayAddress::allowed)
        if (profile == null || url == null) {
            _state.value = ViewerState.Scan(if (profile == null) ScanError.BAD_CODE else ScanError.NO_RELAY)
            return
        }
        val next = Attempt(profile.publicKey, url, randomBytes(16).hex())
        attempt = next
        _state.value = ViewerState.Waiting(Pairing.code(next.camera, publicKey, next.nonce), tor = Tor.isOnion(url))
        relay = Relay(
            url = url,
            privateKey = privateKey,
            filter = Pairing.filter(publicKey),
            onConnected = { up ->
                waiting { it.copy(relayDown = !up, refused = null) }
                if (up) send(Pairing.REQUEST)
            },
            onResult = { _, accepted, reason -> waiting { it.copy(refused = reason.takeIf { !accepted }) } },
            onEvent = ::receive,
        ).also { it.open() }
        // Ephemeral events are not stored, so keep asking until the camera answers.
        repeater = viewModelScope.launch {
            while (true) {
                delay(5000)
                send(Pairing.REQUEST)
            }
        }
    }

    fun cancel() {
        send(Pairing.CANCEL)
        finish(initialState())
    }

    /** Links one more. */
    fun add() {
        _state.value = ViewerState.Scan()
    }

    /** For a camera that does not know this phone, after restoring a copy. */
    fun askAgain(camera: Peer) = connect(Nip19.nprofile(camera.pubkey.unhex(), camera.relay))

    val hasCameras get() = store.cameras.isNotEmpty()

    /** Back from adding. */
    fun back() {
        _state.value = initialState()
    }

    fun unlink(camera: Peer) {
        store.cameras = store.cameras.filter { it.pubkey != camera.pubkey }
        _state.value = initialState()
    }

    /** Keeps the name a camera gives itself, to show it while it is away. */
    fun renamed(camera: Peer, name: String) {
        if (store.cameras.none { it.pubkey == camera.pubkey && it.name != name }) return
        store.cameras = store.cameras.map { if (it.pubkey == camera.pubkey) it.copy(name = name) else it }
        if (_state.value is ViewerState.Linked) _state.value = ViewerState.Linked(store.cameras)
    }

    /** The camera has another address for this phone. [change] is its date, to do it only once. */
    fun moved(camera: Peer, change: Long, address: String) = edit(camera) {
        if (it.move == change) it else it.copy(relay = address, other = it.relay.takeIf { old -> old != address }.orEmpty(), move = change)
    }

    /** The address works: the other one is no longer needed. */
    fun arrived(camera: Peer) = edit(camera) { it.copy(other = "") }

    /** The new address does not work here, for example without Tailscale: back to the other one. */
    fun goBack(camera: Peer) = edit(camera) { if (it.other.isEmpty()) it else it.copy(relay = it.other, other = it.relay) }

    private fun edit(camera: Peer, change: (Peer) -> Peer) {
        val next = store.cameras.map { if (it.pubkey == camera.pubkey) change(it) else it }
        if (next == store.cameras) return
        store.cameras = next
        if (_state.value is ViewerState.Linked) _state.value = ViewerState.Linked(next)
    }

    private fun receive(event: Event) {
        val current = attempt ?: return
        if (event.pubkey != current.camera.hex()) return
        val message = Pairing.open(event, privateKey)?.takeIf { it.nonce == current.nonce } ?: return
        when (message.type) {
            Pairing.ACCEPT -> {
                val camera = Peer(event.pubkey, message.name, current.relayUrl)
                store.cameras = store.cameras.filter { it.pubkey != camera.pubkey } + camera
                store.offerNotify = true
                finish(ViewerState.Linked(store.cameras))
            }
            Pairing.REJECT -> finish(ViewerState.Scan(ScanError.REJECTED))
        }
    }

    private fun send(type: String) {
        val current = attempt ?: return
        relay?.publish(Pairing.seal(privateKey, current.camera, Message(type, current.nonce, Build.MODEL)))
    }

    private fun waiting(change: (ViewerState.Waiting) -> ViewerState.Waiting) {
        (_state.value as? ViewerState.Waiting)?.let { _state.value = change(it) }
    }

    private fun finish(next: ViewerState) {
        repeater?.cancel()
        relay?.close()
        relay = null
        attempt = null
        _state.value = next
    }

    private fun initialState() = store.cameras.takeIf { it.isNotEmpty() }?.let { ViewerState.Linked(it) } ?: ViewerState.Scan()

    override fun onCleared() {
        relay?.close()
    }
}
