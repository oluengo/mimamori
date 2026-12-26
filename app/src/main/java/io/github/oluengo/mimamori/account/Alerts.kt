package io.github.oluengo.mimamori.account

import io.github.oluengo.mimamori.CITRINE_PORT
import io.github.oluengo.mimamori.nostr.GiftWrap
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.unhex
import kotlinx.coroutines.delay

/** Private messages from the camera to its viewers' accounts. */
class Alerts(private val privateKey: ByteArray) {
    private class Known(val inbox: Net.Inbox, val at: Long)

    /** [refused] are the account's own message relays, when none of them took it. */
    data class Result(val sent: Boolean, val refused: List<String> = emptyList())

    private val known = java.util.concurrent.ConcurrentHashMap<String, Known>()

    /** Whether some relay took it. Tries again for a while: the network may be coming back. */
    suspend fun send(account: String, text: String, tries: Int = 3, fresh: Boolean = false): Result {
        val message = GiftWrap.wrap(privateKey, account.unhex(), text)
        var refused = emptyList<String>()
        repeat(tries) { attempt ->
            if (attempt > 0) delay(30_000)
            val inbox = inbox(account, fresh)
            // Its message relays; if they are closed or refuse, where it reads; and if not, public ones.
            for (relays in listOf(inbox.own, inbox.read, Net.defaults)) {
                if (relays.isEmpty()) continue
                if (Net.deliver(relays, message).isNotEmpty()) {
                    // Also in this phone's relay, if it takes it.
                    Net.publish(listOf("ws://127.0.0.1:$CITRINE_PORT"), message)
                    return Result(true, refused)
                }
                if (relays === inbox.own) refused = relays
            }
        }
        return Result(false, refused)
    }

    private suspend fun inbox(account: String, fresh: Boolean): Net.Inbox {
        val now = System.currentTimeMillis()
        val last = known[account]
        if (!fresh && last != null && now - last.at < 6 * 3600_000L) return last.inbox
        val inbox = Net.inboxes(account) ?: return last?.inbox ?: Net.Inbox(emptyList(), emptyList())
        known[account] = Known(inbox, now)
        return inbox
    }
}
