package io.github.oluengo.mimamori.nostr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** One-off questions to public relays and messages for them. */
object Net {
    /** For who has not published a list of relays. */
    @Volatile var defaults = listOf("wss://relay.damus.io", "wss://nos.lol", "wss://relay.primal.net")

    private const val SUBSCRIPTION = "mimamori"
    private const val MAX_RELAYS = 5

    /** The valid events the relays have. Null if none of them answered. */
    suspend fun query(relays: List<String>, filter: JsonObject): List<Event>? {
        val answers = each(relays) { url ->
            val events = CopyOnWriteArrayList<Event>()
            val first = JsonArray(listOf(JsonPrimitive("REQ"), JsonPrimitive(SUBSCRIPTION), filter)).toString()
            talk(url, first) { message ->
                when (message[0].jsonPrimitive.content) {
                    "EVENT" -> null.also { events += Event.fromJson(message[2].jsonObject) }
                    "EOSE" -> events.toList()
                    else -> null
                }
            }
        }.filterNotNull()
        if (answers.isEmpty()) return null
        return withContext(Dispatchers.Default) { answers.flatten().distinctBy { it.id }.filter { it.isValid() } }
    }

    /** How many relays took it. */
    suspend fun publish(relays: List<String>, event: Event): Int = deliver(relays, event).size

    /** Which relays took it. */
    suspend fun deliver(relays: List<String>, event: Event): List<String> {
        val first = JsonArray(listOf(JsonPrimitive("EVENT"), event.toJson())).toString()
        return each(relays) { url ->
            val taken = talk(url, first) { message ->
                val ours = message[0].jsonPrimitive.content == "OK" && message[1].jsonPrimitive.content == event.id
                val taken = ours && message[2].jsonPrimitive.booleanOrNull == true
                val waits = message.getOrNull(3)?.jsonPrimitive?.content.orEmpty().startsWith("auth-required")
                if (ours && (taken || !waits)) taken else null
            }
            url.takeIf { taken == true }
        }.filterNotNull()
    }

    fun filter(kinds: List<Int>, author: String, d: String? = null) = JsonObject(
        buildMap {
            put("kinds", JsonArray(kinds.map(::JsonPrimitive)))
            put("authors", JsonArray(listOf(JsonPrimitive(author))))
            if (d != null) put("#d", JsonArray(listOf(JsonPrimitive(d))))
        },
    )

    /** Where somebody writes (NIP-65). Null without network. */
    suspend fun outbox(pubkey: String): List<String>? {
        val list = query(defaults, filter(listOf(10002), pubkey))?.filter { it.pubkey == pubkey && it.kind == 10002 } ?: return null
        return relays(list, "r") { it.getOrNull(2) != "read" }.ifEmpty { defaults }
    }

    /** Where somebody receives private messages: [own] if they say so (NIP-17), and where they read. */
    class Inbox(val own: List<String>, val read: List<String>)

    /** Null without network. */
    suspend fun inboxes(pubkey: String): Inbox? {
        val lists = query(defaults, filter(listOf(10050, 10002), pubkey))?.filter { it.pubkey == pubkey } ?: return null
        return Inbox(
            relays(lists.filter { it.kind == 10050 }, "relay") { true },
            relays(lists.filter { it.kind == 10002 }, "r") { it.getOrNull(2) != "write" },
        )
    }

    suspend fun inbox(pubkey: String): List<String>? = inboxes(pubkey)?.run { own.ifEmpty { read }.ifEmpty { defaults } }

    private fun relays(lists: List<Event>, tag: String, wanted: (List<String>) -> Boolean) = lists.maxByOrNull { it.createdAt }?.tags.orEmpty()
        .filter { it.firstOrNull() == tag && it.size > 1 && wanted(it) }
        .map { it[1].trim().trimEnd('/') }
        .filter { it.startsWith("wss://") || it.startsWith("ws://") }
        .distinct().take(MAX_RELAYS)

    private suspend fun <T> each(relays: List<String>, action: suspend (String) -> T): List<T> =
        coroutineScope { relays.distinct().map { async(Dispatchers.IO) { action(it) } }.awaitAll() }

    /** Sends [first] and listens until [answer] gives something. */
    private suspend fun <T : Any> talk(url: String, first: String, answer: (JsonArray) -> T?): T? = withTimeoutOrNull(10_000) {
        suspendCancellableCoroutine { waiting ->
            val done = AtomicBoolean()
            fun finish(value: T?) {
                if (done.compareAndSet(false, true)) waiting.resume(value)
            }
            val request = runCatching { Request.Builder().url(url).build() }.getOrNull()
            if (request == null) {
                finish(null)
                return@suspendCancellableCoroutine
            }
            val socket = Relay.client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(first)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val message = Json.parseToJsonElement(text).jsonArray
                        if (message[0].jsonPrimitive.content == "AUTH") {
                            // With a key made up for this: the relay does not get to know which camera this is.
                            val tags = listOf(listOf("relay", url), listOf("challenge", message[1].jsonPrimitive.content))
                            val event = Event.create(Keys.generate(), 22242, tags, "")
                            webSocket.send(JsonArray(listOf(JsonPrimitive("AUTH"), event.toJson())).toString())
                            webSocket.send(first)
                        } else {
                            answer(message)?.let {
                                finish(it)
                                webSocket.close(1000, null)
                            }
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    finish(null)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish(null)
            })
            waiting.invokeOnCancellation { socket.cancel() }
        }
    }
}
