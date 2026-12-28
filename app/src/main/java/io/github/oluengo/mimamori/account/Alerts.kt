package io.github.oluengo.mimamori.account

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import io.github.oluengo.mimamori.CITRINE_PORT
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.GiftWrap
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.unhex
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Each time there is a network again; not for the one there already is. */
fun online(context: Context): Flow<Unit> = callbackFlow {
    val networks = context.getSystemService(ConnectivityManager::class.java)
    val now = networks.activeNetwork
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (network != now) trySend(Unit)
        }
    }
    networks.registerDefaultNetworkCallback(callback)
    awaitClose { networks.unregisterNetworkCallback(callback) }
}

/** Private messages from the camera to its viewers' accounts. */
class Alerts(private val privateKey: ByteArray) {
    private class Known(val inbox: Net.Inbox, val at: Long)

    /** [refused] are the account's own message relays, when none of them took it. */
    data class Result(val sent: Boolean, val refused: List<String> = emptyList())

    private val known = java.util.concurrent.ConcurrentHashMap<String, Known>()

    /**
     * Until some relay takes it, for an hour at most: waiting longer and longer, or as soon as
     * [online] says that there is a network again.
     */
    suspend fun insist(account: String, text: String, online: Flow<Unit>, firstWait: Long = 15_000): Boolean = withTimeoutOrNull(3600_000L) {
        val message = GiftWrap.wrap(privateKey, account.unhex(), text)
        var wait = firstWait
        while (!deliver(account, message, fresh = false).sent) {
            withTimeoutOrNull(wait) { online.first() }
            wait = minOf(wait * 2, 300_000)
        }
        true
    } ?: false

    /** Once. */
    suspend fun send(account: String, text: String, fresh: Boolean = false): Result =
        deliver(account, GiftWrap.wrap(privateKey, account.unhex(), text), fresh)

    private suspend fun deliver(account: String, message: Event, fresh: Boolean): Result {
        var refused = emptyList<String>()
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
