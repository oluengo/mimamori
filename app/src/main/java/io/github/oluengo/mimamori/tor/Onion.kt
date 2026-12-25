package io.github.oluengo.mimamori.tor

import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.hex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.freehaven.tor.control.TorControlCommands

/** The camera's own address in Tor. It leads to Mimamori and to nothing else in this phone. Main thread. */
object Onion {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val users = mutableSetOf<Any>()
    private var publishing: Job? = null

    /** Null while nobody needs it. */
    var server: OnionServer? = null
        private set

    private val _address = MutableStateFlow<String?>(null)

    /** "….onion", once Tor knows it. */
    val address = _address.asStateFlow()

    fun use(who: Any) {
        if (!users.add(who) || server != null) return
        val store = Store(Tor.app)
        val next = OnionServer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex())
        server = next
        Tor.use(this)
        publishing = scope.launch {
            Tor.ready.first { it }
            if (Tor.pretend) {
                show("camera.onion:${next.port}")
                return@launch
            }
            Tor.note(R.string.tor_publishing)
            while (true) {
                publish(store, next.port)?.let {
                    show(it)
                    Tor.note(R.string.tor_published)
                    return@launch
                }
                delay(3000)
            }
        }
    }

    fun leave(who: Any) {
        if (!users.remove(who) || users.isNotEmpty()) return
        publishing?.cancel()
        val service = _address.value?.removeSuffix(".onion")
        _address.value = null
        server?.close()
        server = null
        if (service != null && !Tor.pretend) scope.launch { Tor.control { it.delOnion(service) } }
        Tor.leave(this)
    }

    private fun show(address: String) {
        server?.host = address.substringBefore(':')
        _address.value = address
    }

    /** Always the same address, whose key is kept like the others. */
    private suspend fun publish(store: Store, port: Int): String? {
        val known = store.onion
        val answer = Tor.control {
            // An earlier one that could not be taken away.
            if (known != null) runCatching { it.delOnion(known.first) }
            it.addOnion(known?.second ?: "NEW:ED25519-V3", mapOf(80 to "127.0.0.1:$port"), listOf("Detach"))
        } ?: return null
        val name = answer[TorControlCommands.HS_ADDRESS]?.removeSuffix(".onion") ?: known?.first ?: return null
        answer[TorControlCommands.HS_PRIVKEY]?.let { store.onion = name to it }
        return "$name.onion"
    }
}
