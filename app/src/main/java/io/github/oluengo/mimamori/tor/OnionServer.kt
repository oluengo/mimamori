package io.github.oluengo.mimamori.tor

import android.util.Base64
import android.util.Log
import io.github.oluengo.mimamori.Pairing
import io.github.oluengo.mimamori.live.WebRtc
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.randomBytes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * What answers behind the camera's .onion address: WebSocket, only reachable from this phone and Tor.
 *
 * - `/` is a tiny relay that only takes messages for this camera, and only gives each key its own.
 * - `/live` is the live view of a key: video, orders and clips.
 *
 * In both, whoever connects has to sign a challenge (NIP-42) before getting anything.
 */
class OnionServer(private val camera: String) {
    /** Messages for the camera, on the main thread. */
    val listeners = CopyOnWriteArraySet<(Event) -> Unit>()

    /** Somebody proved who they are and wants the live view; on the main thread. */
    @Volatile var onLive: ((String, Connection) -> Unit)? = null

    /** The .onion address, without which nobody can prove anything. */
    @Volatile var host: String? = null

    private val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    val port: Int = server.localPort
    private val connections = CopyOnWriteArraySet<Connection>()

    /** For keys that have not connected yet, or are not done proving it: when, for whom, what. */
    private val waiting = ArrayDeque<Triple<Long, String, Event>>()

    init {
        thread(name = "onion", isDaemon = true) {
            try {
                while (true) {
                    val socket = server.accept()
                    if (connections.size >= MAX_CONNECTIONS) socket.close() else Connection(socket).start()
                }
            } catch (e: IOException) {
                // Closed.
            }
        }
    }

    fun publish(event: Event, to: String) {
        val there = connections.filter { it.subscription != null && it.pubkey == to }
        there.forEach { it.give(event) }
        if (there.isEmpty()) synchronized(waiting) {
            waiting += Triple(System.currentTimeMillis(), to, event)
            if (waiting.size > 50) waiting.removeFirst()
        }
    }

    fun close() {
        runCatching { server.close() }
        connections.forEach { it.close() }
        listeners.clear()
        onLive = null
    }

    inner class Connection(private val socket: Socket) {
        private val challenge = randomBytes(16).hex()
        private var live = false

        /** Null until proved. */
        @Volatile var pubkey: String? = null
            private set
        @Volatile var subscription: String? = null
            private set

        // Set by whoever takes the live view, before telling the other side that it may talk.
        @Volatile var onText: (String) -> Unit = {}
        @Volatile var onClosed: () -> Unit = {}

        private val lock = Object()
        private val urgent = ArrayDeque<ByteArray>()
        private val bulk = ArrayDeque<ByteArray>()
        private var queued = 0L
        private var closed = false

        fun start() {
            connections += this
            thread(name = "onion in", isDaemon = true) {
                try {
                    socket.soTimeout = 60_000
                    socket.tcpNoDelay = true
                    // What waits here can no longer be overtaken by something more urgent.
                    socket.sendBufferSize = 64 * 1024
                    val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                    greet(input)
                    thread(name = "onion out", isDaemon = true, block = ::write)
                    say("AUTH", challenge)
                    read(input)
                } catch (e: Exception) {
                    if (e !is IOException) Log.w("Mimamori", "Onion", e)
                } finally {
                    close()
                }
            }
        }

        private fun greet(input: DataInputStream) {
            val lines = mutableListOf<String>()
            var size = 0
            while (true) {
                val line = StringBuilder()
                while (true) {
                    val letter = input.read()
                    if (letter < 0 || ++size > 8192) throw IOException("bad request")
                    if (letter == '\n'.code) break
                    if (letter != '\r'.code) line.append(letter.toChar())
                }
                if (line.isEmpty()) break
                lines += line.toString()
            }
            val request = lines.first().split(" ")
            val key = lines.find { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }?.substringAfter(':')?.trim()
            if (request.size < 2 || request[0] != "GET" || request[1] !in setOf("/", "/live") || key == null) throw IOException("bad request")
            live = request[1] == "/live"
            val accept = MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray())
            val answer = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " +
                Base64.encodeToString(accept, Base64.NO_WRAP) + "\r\n\r\n"
            socket.getOutputStream().write(answer.toByteArray())
        }

        private fun read(input: DataInputStream) {
            while (true) {
                val first = input.readUnsignedByte()
                val second = input.readUnsignedByte()
                val length = when (val short = second and 0x7f) {
                    126 -> input.readUnsignedShort().toLong()
                    127 -> input.readLong()
                    else -> short.toLong()
                }
                // Always masked, never in parts: that is how the app sends them.
                if (first and 0x80 == 0 || second and 0x80 == 0) throw IOException("bad frame")
                if (length !in 0..(if (pubkey == null) MAX_STRANGER else MAX_MESSAGE)) throw IOException("too long")
                val mask = ByteArray(4).also(input::readFully)
                val data = ByteArray(length.toInt()).also(input::readFully)
                for (i in data.indices) data[i] = (data[i].toInt() xor mask[i and 3].toInt()).toByte()
                when (first and 0x0f) {
                    TEXT -> receive(String(data))
                    CLOSE -> return
                    PING -> enqueue(PONG, data, true)
                }
            }
        }

        private fun receive(text: String) {
            if (live && pubkey != null) {
                onText(text)
                return
            }
            val message = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrNull() ?: return
            when (message[0].jsonPrimitive.content) {
                "AUTH" -> prove(Event.fromJson(message[1].jsonObject))
                "REQ" -> if (!live) {
                    val name = message[1].jsonPrimitive.content
                    if (pubkey == null) say("CLOSED", name, "auth-required: say who you are") else listen(name)
                }
                "EVENT" -> if (!live) {
                    val event = Event.fromJson(message[1].jsonObject)
                    val fine = event.kind == Pairing.KIND && listOf("p", camera) in event.tags && event.isValid()
                    send(JsonArray(listOf(JsonPrimitive("OK"), JsonPrimitive(event.id), JsonPrimitive(fine), JsonPrimitive(if (fine) "" else "blocked: only for this camera"))))
                    if (fine) WebRtc.onMain { listeners.forEach { it(event) } }
                }
            }
        }

        private fun prove(event: Event) {
            fun tag(name: String) = event.tags.find { it.size > 1 && it[0] == name }?.get(1)
            val fresh = abs(System.currentTimeMillis() / 1000 - event.createdAt) <= 600
            // The address is signed too, so that nobody in between can use it here.
            val here = tag("relay")?.substringAfter("://")?.substringBefore('/')?.substringBefore(':')
            val fine = event.kind == 22242 && tag("challenge") == challenge && fresh && here != null && here == host && event.isValid()
            send(JsonArray(listOf(JsonPrimitive("OK"), JsonPrimitive(event.id), JsonPrimitive(fine), JsonPrimitive(""))))
            if (!fine || pubkey != null) return
            pubkey = event.pubkey
            // From now on, its pings and acknowledgements tell that it is still there.
            socket.soTimeout = 5 * 60_000
            if (live) WebRtc.onMain { onLive?.invoke(event.pubkey, this) ?: close() }
        }

        private fun listen(name: String) {
            subscription = name
            send(JsonArray(listOf(JsonPrimitive("EOSE"), JsonPrimitive(name))))
            val now = System.currentTimeMillis()
            val mine = synchronized(waiting) {
                waiting.removeAll { now - it.first > KEPT }
                waiting.filter { it.second == pubkey }.also { waiting.removeAll(it) }
            }
            mine.forEach { give(it.third) }
        }

        fun give(event: Event) = send(JsonArray(listOf(JsonPrimitive("EVENT"), JsonPrimitive(subscription), event.toJson())))

        /** The connection's own messages are lists; those of the live view are objects. */
        fun say(vararg words: String) = send(JsonArray(words.map(::JsonPrimitive)))

        private fun send(json: JsonElement): Boolean = send(json.toString())

        fun send(text: String) = enqueue(TEXT, text.toByteArray(), true)

        /** [first]: before what is not urgent. */
        fun send(data: ByteArray, first: Boolean) = enqueue(BINARY, data, first)

        /** Bytes that have not left, or null once closed. */
        fun waiting(): Long? = synchronized(lock) { queued.takeIf { !closed } }

        private fun enqueue(kind: Int, data: ByteArray, first: Boolean): Boolean {
            val head = when {
                data.size < 126 -> byteArrayOf((0x80 or kind).toByte(), data.size.toByte())
                data.size < 65536 -> byteArrayOf((0x80 or kind).toByte(), 126, (data.size shr 8).toByte(), data.size.toByte())
                else -> byteArrayOf((0x80 or kind).toByte(), 127, 0, 0, 0, 0) + ByteArray(4) { (data.size shr (24 - 8 * it)).toByte() }
            }
            synchronized(lock) {
                if (closed) return false
                val line = if (first) urgent else bulk
                line.addLast(head + data)
                queued += head.size + data.size
                lock.notifyAll()
            }
            return true
        }

        private fun write() {
            try {
                val output = socket.getOutputStream()
                while (true) {
                    val next = synchronized(lock) {
                        while (urgent.isEmpty() && bulk.isEmpty()) {
                            if (closed) return
                            lock.wait()
                        }
                        urgent.removeFirstOrNull() ?: bulk.removeFirst()
                    }
                    output.write(next)
                    synchronized(lock) { queued -= next.size }
                }
            } catch (e: IOException) {
                close()
            } finally {
                runCatching { socket.close() }
            }
        }

        /** What was already said still leaves, if it can. */
        fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
                bulk.clear()
                lock.notifyAll()
            }
            connections -= this
            // A write that never ends would keep it open.
            thread(isDaemon = true) {
                Thread.sleep(2000)
                runCatching { socket.close() }
            }
            WebRtc.onMain { onClosed() }
        }
    }

    private companion object {
        const val MAX_CONNECTIONS = 24
        const val MAX_STRANGER = 8L * 1024
        const val MAX_MESSAGE = 256L * 1024
        const val KEPT = 30_000L
        const val TEXT = 1
        const val BINARY = 2
        const val CLOSE = 8
        const val PING = 9
        const val PONG = 10
    }
}
