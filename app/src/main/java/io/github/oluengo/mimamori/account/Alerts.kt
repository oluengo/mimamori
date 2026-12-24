package io.github.oluengo.mimamori.account

import io.github.oluengo.mimamori.CITRINE_PORT
import io.github.oluengo.mimamori.nostr.GiftWrap
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.unhex
import kotlinx.coroutines.delay

/** Private messages from the camera to its viewers' accounts. */
class Alerts(private val privateKey: ByteArray) {
    private class Inbox(val relays: List<String>, val at: Long)

    private val inboxes = java.util.concurrent.ConcurrentHashMap<String, Inbox>()

    /** Whether some relay took it. Tries again for a while: the network may be coming back. */
    suspend fun send(account: String, text: String, tries: Int = 3): Boolean {
        val message = GiftWrap.wrap(privateKey, account.unhex(), text)
        repeat(tries) { attempt ->
            if (attempt > 0) delay(30_000)
            if (Net.publish(inbox(account), message) > 0) {
                // Also in this phone's relay, if it takes it.
                Net.publish(listOf("ws://127.0.0.1:$CITRINE_PORT"), message)
                return true
            }
        }
        return false
    }

    private suspend fun inbox(account: String): List<String> {
        val now = System.currentTimeMillis()
        inboxes[account]?.takeIf { now - it.at < 6 * 3600_000L }?.let { return it.relays }
        val relays = Net.inbox(account) ?: return inboxes[account]?.relays ?: Net.defaults
        inboxes[account] = Inbox(relays, now)
        return relays
    }
}
