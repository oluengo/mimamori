package io.github.oluengo.mimamori.nostr

import io.github.oluengo.mimamori.CITRINE_PORT
import io.github.oluengo.mimamori.tor.Onion
import io.github.oluengo.mimamori.tor.OnionServer
import kotlinx.serialization.json.JsonObject

/**
 * Where the camera listens: always in this phone's relay and, for browsers, which cannot reach it,
 * also in public ones if the owner allows it. Whoever comes through Tor writes to the camera itself. Each viewer is answered where it was heard. Main thread.
 */
class CameraRelays(
    private val privateKey: ByteArray,
    private val filter: () -> JsonObject,
    onConnected: (Boolean) -> Unit,
    onResult: (String, Boolean, String) -> Unit,
    private val onEvent: (Event) -> Unit,
) {
    private val local = Relay("ws://127.0.0.1:$CITRINE_PORT", privateKey, filter(), onConnected, onResult) { receive(it, false) }
    private var public = emptyList<Relay>()
    private val fromPublic = mutableSetOf<String>()
    private var onion: OnionServer? = null
    private val fromOnion = mutableSetOf<String>()
    private val onOnion: (Event) -> Unit = {
        fromOnion += it.pubkey
        if (fromOnion.size > 200) fromOnion.remove(fromOnion.first())
        onEvent(it)
    }
    private val seen = ArrayDeque<String>()

    fun open(web: Boolean) {
        local.open()
        setWeb(web)
    }

    fun setWeb(on: Boolean) {
        if (on == public.isNotEmpty()) return
        public.forEach { it.close() }
        public = if (!on) emptyList() else Net.defaults.map { url ->
            Relay(url, privateKey, filter(), onConnected = {}, onResult = { _, _, _ -> }, longestWait = 60_000) { receive(it, true) }.also { it.open() }
        }
    }

    /** Opens or leaves the camera's own address in Tor. */
    fun setTor(on: Boolean) {
        if (on == (onion != null)) return
        if (on) {
            Onion.use(this)
            onion = Onion.server?.also { it.listeners += onOnion }
        } else {
            onion?.listeners?.remove(onOnion)
            onion = null
            Onion.leave(this)
        }
    }

    /** Whether the last message of this key came through Tor. */
    fun cameByTor(viewer: String) = viewer in fromOnion

    /** Whether it came through public relays, as browsers do. */
    fun cameByWeb(viewer: String) = viewer in fromPublic

    /** Only in this phone's relay. */
    fun publishHere(event: Event) = local.publish(event)

    fun publish(event: Event, to: String) {
        if (to in fromOnion) onion?.publish(event, to) else if (to in fromPublic) public.forEach { it.publish(event) } else local.publish(event)
    }

    fun close() {
        setTor(false)
        local.close()
        public.forEach { it.close() }
        public = emptyList()
    }

    private fun receive(event: Event, isPublic: Boolean) {
        // Public relays all bring the same message.
        if (event.id in seen) return
        seen += event.id
        if (seen.size > 200) seen.removeFirst()
        fromOnion -= event.pubkey
        if (isPublic) fromPublic += event.pubkey else fromPublic -= event.pubkey
        if (fromPublic.size > 200) fromPublic.remove(fromPublic.first())
        onEvent(event)
    }
}
