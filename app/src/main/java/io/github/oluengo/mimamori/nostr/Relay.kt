package io.github.oluengo.mimamori.nostr

import android.os.Handler
import android.os.Looper
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.tor.Tor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * One relay connection with one subscription. Reconnects until [close] is called.
 * Every callback arrives on the main thread.
 */
class Relay(
    private val url: String,
    private val privateKey: ByteArray,
    private val filter: JsonObject,
    private val onConnected: (Boolean) -> Unit,
    /** Event id, whether the relay took it, and why not. */
    private val onResult: (String, Boolean, String) -> Unit,
    /** Between attempts it waits longer and longer, up to this. */
    private val longestWait: Long = 3000,
    private val client: OkHttpClient = Relay.client,
    private val onEvent: (Event) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var closed = false
    private var failures = 0
    private val reopen = Runnable(::open)
    private var resting = false
    private val onion = Tor.isOnion(url)

    fun open() {
        if (closed) return
        resting = false
        val request = if (RelayAddress.allowed(url)) runCatching { Request.Builder().url(url).build() }.getOrNull() else null
        if (request == null) {
            onConnected(false)
            return
        }
        if (onion) {
            Tor.use(this)
            if (!Tor.ready.value) {
                onConnected(false)
                resting = true
                main.postDelayed(reopen, 1000)
                return
            }
        }
        if (onion) Tor.note(R.string.tor_searching)
        socket = (if (onion) Tor.over(client) else client).newWebSocket(request, listener)
    }

    fun publish(event: Event) {
        socket?.send(JsonArray(listOf(JsonPrimitive("EVENT"), event.toJson())).toString())
    }

    /** Without waiting for the next attempt. */
    fun hurry() {
        if (!resting) return
        main.removeCallbacks(reopen)
        failures = 0
        open()
    }

    /** Leaves this connection, which may be broken, for a new one. */
    fun restart() {
        if (closed) return
        main.removeCallbacks(reopen)
        socket?.cancel()
        socket = null
        failures = 0
        open()
    }

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        socket?.close(1000, null)
        if (onion) Tor.leave(this)
        socket = null
    }

    private fun subscribe() {
        socket?.send(JsonArray(listOf(JsonPrimitive("REQ"), JsonPrimitive(SUBSCRIPTION), filter)).toString())
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = post(webSocket) {
            failures = 0
            if (onion) Tor.note(R.string.tor_found)
            subscribe()
            onConnected(true)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrNull() ?: return
            runCatching {
                when (message[0].jsonPrimitive.content) {
                    "EVENT" -> {
                        val event = Event.fromJson(message[2].jsonObject)
                        if (event.isValid()) post(webSocket) { onEvent(event) }
                    }
                    "AUTH" -> authenticate(webSocket, message[1].jsonPrimitive.content)
                    "OK" -> result(webSocket, message[1].jsonPrimitive.content, message[2].jsonPrimitive.booleanOrNull != false, message.getOrNull(3)?.jsonPrimitive?.content.orEmpty())
                    "CLOSED" -> result(webSocket, "", false, message[2].jsonPrimitive.content)
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = retry(webSocket)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (onion && !closed && webSocket === socket) Tor.note(R.string.tor_no_answer, t.message.orEmpty().take(60), bad = true)
            retry(webSocket)
        }
    }

    /** NIP-42: identify ourselves and ask again. */
    private fun authenticate(webSocket: WebSocket, challenge: String) = post(webSocket) {
        val event = Event.create(privateKey, 22242, listOf(listOf("relay", url), listOf("challenge", challenge)), "")
        webSocket.send(JsonArray(listOf(JsonPrimitive("AUTH"), event.toJson())).toString())
        subscribe()
    }

    private fun result(webSocket: WebSocket, id: String, accepted: Boolean, reason: String) {
        // Expected before authenticating; the message is sent again afterwards.
        if (!reason.startsWith("auth-required")) post(webSocket) { onResult(id, accepted, reason) }
    }

    private fun retry(webSocket: WebSocket) = post(webSocket) {
        onConnected(false)
        resting = true
        main.postDelayed(reopen, minOf(3000L shl minOf(failures++, 6), longestWait))
    }

    private fun post(from: WebSocket, action: () -> Unit) {
        main.post { if (!closed && from === socket) action() }
    }

    companion object {
        private const val SUBSCRIPTION = "mimamori"
        val client by lazy {
            OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        }

        /** To listen all day: checks the connection less often. */
        val patient by lazy { client.newBuilder().pingInterval(2, TimeUnit.MINUTES).build() }
    }
}
