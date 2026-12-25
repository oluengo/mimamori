package io.github.oluengo.mimamori

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.oluengo.mimamori.nostr.CameraRelays
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.randomBytes
import io.github.oluengo.mimamori.nostr.unhex
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Citrine's default port. */
const val CITRINE_PORT = 4869

/** How Citrine says that a key is missing from its lists. */
fun isNotAllowed(reason: String) = "pubkey not allowed" in reason

data class PairRequest(val pubkey: String, val nonce: String, val name: String, val code: String)

data class CameraState(
    /** Text of the QR; null while Tailscale is off. */
    val qr: String? = null,
    val relayDown: Boolean = false,
    val refused: String? = null,
    /** The relay does not let this camera's messages through. */
    val notAllowed: Boolean = false,
    val request: PairRequest? = null,
    val viewers: List<Peer> = emptyList(),
)

/** Camera side of pairing. It only listens while its screen is open. */
class CameraModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val privateKey = store.privateKey(Mode.CAMERA)
    private val publicKey = Keys.publicKey(privateKey)
    private val rejected = mutableSetOf<String>()
    private var relays: CameraRelays? = null
    private var ticker: Job? = null
    private var lastSeen = 0L
    private var probes = emptySet<String>()

    /** For the relay's list of allowed keys. */
    val npub: String = Nip19.npub(publicKey)

    private val _state = MutableStateFlow(CameraState(viewers = store.viewers))
    val state = _state.asStateFlow()

    fun start() {
        if (relays != null) return
        _state.update { it.copy(viewers = store.viewers) }
        relays = CameraRelays(
            privateKey = privateKey,
            filter = { Pairing.filter(publicKey) },
            onConnected = { up ->
                _state.update { it.copy(relayDown = !up, refused = null, notAllowed = false) }
                if (up) probe()
            },
            onResult = { id, accepted, reason ->
                when {
                    accepted -> if (id !in probes) _state.update { it.copy(refused = null) }
                    isNotAllowed(reason) -> _state.update { it.copy(notAllowed = true) }
                    else -> _state.update { it.copy(refused = reason) }
                }
            },
            onEvent = ::receive,
        ).also { it.open(store.web) }
        ticker = viewModelScope.launch {
            while (true) {
                val address = Tailscale.address()
                _state.update { it.copy(qr = address?.let { ip -> Nip19.nprofile(publicKey, "ws://$ip:$CITRINE_PORT") }) }
                // The viewer repeats its request; if it stops, it has gone away.
                if (System.currentTimeMillis() - lastSeen > 20_000) _state.update { it.copy(request = null) }
                delay(2000)
            }
        }
    }

    /**
     * A message from a stranger to the camera, and one back. The relay's answers tell whether
     * viewers can get through before anybody tries. Runs again when the relay restarts.
     */
    private fun probe() {
        val stranger = Keys.generate()
        val message = Message(Pairing.PROBE, randomBytes(16).hex(), "")
        val events = listOf(
            Pairing.seal(stranger, publicKey, message),
            Pairing.seal(privateKey, Keys.publicKey(stranger), message),
        )
        probes = events.map { it.id }.toSet()
        events.forEach { relays?.publishHere(it) }
    }

    fun stop() {
        relays?.close()
        relays = null
        ticker?.cancel()
        _state.update { it.copy(request = null) }
    }

    fun approve(permissions: Set<Permission>) {
        val request = _state.value.request ?: return
        saveViewers(store.viewers.filter { it.pubkey != request.pubkey } + Peer(request.pubkey, request.name, permissions = permissions))
        reply(request.pubkey, request.nonce, Pairing.ACCEPT)
        _state.update { it.copy(request = null) }
    }

    fun reject() {
        val request = _state.value.request ?: return
        rejected += request.nonce
        reply(request.pubkey, request.nonce, Pairing.REJECT)
        _state.update { it.copy(request = null) }
    }

    fun remove(viewer: Peer) = saveViewers(store.viewers.filter { it.pubkey != viewer.pubkey })

    fun change(viewer: Peer) = saveViewers(store.viewers.map { if (it.pubkey == viewer.pubkey) viewer.copy(alerts = it.alerts, notify = it.notify) else it })

    private fun saveViewers(viewers: List<Peer>) {
        store.viewers = viewers
        CameraService.current?.permissionsChanged()
        _state.update { it.copy(viewers = viewers) }
    }

    private fun receive(event: Event) {
        val message = Pairing.open(event, privateKey) ?: return
        val current = _state.value.request
        val isCurrent = current?.pubkey == event.pubkey && current.nonce == message.nonce
        when (message.type) {
            Pairing.CANCEL -> if (isCurrent) _state.update { it.copy(request = null) }
            Pairing.REQUEST -> when {
                message.nonce in rejected -> reply(event.pubkey, message.nonce, Pairing.REJECT)
                store.viewers.any { it.pubkey == event.pubkey } -> reply(event.pubkey, message.nonce, Pairing.ACCEPT)
                isCurrent -> lastSeen = System.currentTimeMillis()
                // One at a time: any other viewer keeps asking and gets its turn.
                current == null -> {
                    lastSeen = System.currentTimeMillis()
                    val code = Pairing.code(publicKey, event.pubkey.unhex(), message.nonce)
                    _state.update { it.copy(request = PairRequest(event.pubkey, message.nonce, message.name, code)) }
                }
            }
        }
    }

    private fun reply(viewer: String, nonce: String, type: String) {
        relays?.publish(Pairing.seal(privateKey, viewer.unhex(), Message(type, nonce, store.cameraName)), viewer)
    }

    override fun onCleared() = stop()
}
