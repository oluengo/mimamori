package io.github.oluengo.mimamori.tor

import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.live.ControlChannel
import io.github.oluengo.mimamori.live.WebRtc
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Relay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.webrtc.EglBase
import org.webrtc.VideoFrame
import java.nio.ByteBuffer

/** Viewer side of a live view through Tor: one connection for the video, the orders and the clips. */
class OnionLive(
    private val url: String,
    private val privateKey: ByteArray,
    egl: EglBase.Context,
    /** The camera lets this phone in. Main thread, like the next two. */
    private val onReady: () -> Unit,
    private val onDenied: () -> Unit,
    private val onClosed: () -> Unit,
    onFrame: (VideoFrame) -> Unit,
) : ControlChannel {
    /** On the main thread, so that nothing is said before [onReady]. */
    var onText: (String) -> Unit = {}

    /** On the connection's thread. */
    @Volatile var onBytes: (ByteArray) -> Unit = {}

    @Volatile private var open = false
    @Volatile private var closed = false
    private val picture = OnionPicture(egl, onFrame) { order("key") }
    private val socket: WebSocket = Tor.over(Relay.client).newWebSocket(
        Request.Builder().url(url.trimEnd('/') + "/live").build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = Tor.note(R.string.tor_found)

            override fun onMessage(webSocket: WebSocket, text: String) = receive(webSocket, text)

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val data = bytes.toByteArray()
                when (data.firstOrNull()) {
                    OnionVideo.VIDEO -> if (data.size > OnionVideo.HEADER) {
                        // Before showing it: what matters is how full the way is.
                        webSocket.send("""{"t":"ack","n":${ByteBuffer.wrap(data, 2, 4).int}}""")
                        if (!closed) picture.receive(data)
                    }
                    OnionVideo.PIECE -> onBytes(data.copyOfRange(1, data.size))
                    else -> Unit
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost("")

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(t.message.orEmpty())
        },
    )

    private fun lost(reason: String) {
        if (!closed) Tor.note(R.string.tor_no_answer, reason.take(60), bad = true)
        open = false
        WebRtc.onMain { if (!closed) onClosed() }
    }

    private fun receive(webSocket: WebSocket, text: String) {
        if (text.startsWith("{")) return WebRtc.onMain { if (!closed) onText(text) }
        val message = runCatching { Json.parseToJsonElement(text).jsonArray.map { it.jsonPrimitive.content } }.getOrNull() ?: return
        when (message.firstOrNull()) {
            "AUTH" -> {
                val event = Event.create(privateKey, 22242, listOf(listOf("relay", url), listOf("challenge", message[1])), "")
                webSocket.send(JsonArray(listOf(JsonPrimitive("AUTH"), event.toJson())).toString())
            }
            "READY" -> {
                open = true
                Tor.note(R.string.tor_inside)
                WebRtc.onMain { if (!closed) onReady() }
            }
            "DENIED" -> WebRtc.onMain { if (!closed) onDenied() }
        }
    }

    private fun order(type: String) = socket.send("""{"t":"$type"}""")

    override fun send(text: String) = open && socket.send(text)

    /** The viewer only sends texts. */
    override fun send(bytes: ByteArray) = false

    override fun waiting(): Long? = if (open) socket.queueSize() else null

    /** Also hangs up. Main thread. */
    override fun close() {
        if (closed) return
        closed = true
        open = false
        // Not politely: what was on its way is no longer wanted.
        socket.cancel()
        picture.release()
    }
}

/** Camera side: the orders and clips of a viewer that came through Tor. */
class OnionControl(private val connection: OnionServer.Connection) : ControlChannel {
    override fun send(text: String) = connection.send(text)
    override fun send(bytes: ByteArray) = connection.send(byteArrayOf(OnionVideo.PIECE) + bytes, first = false)
    override fun waiting() = connection.waiting()
    override fun close() = connection.close()
}
