package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip44
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.sha256
import io.github.oluengo.mimamori.nostr.unhex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs

/** Messages between a camera and a viewer: encrypted, inside ephemeral events the relay does not store. */
class Message(val type: String, val nonce: String, val name: String, val data: String = "")

object Pairing {
    const val KIND = 25050
    const val REQUEST = "pair_request"
    const val CANCEL = "pair_cancel"
    const val ACCEPT = "pair_accept"
    const val REJECT = "pair_reject"

    /** Only checks whether the relay lets messages through; nobody acts on it. */
    const val PROBE = "probe"

    /** Live view. The nonce identifies the session; offer and answer carry the SDP in [Message.data]. */
    const val LIVE_START = "live_start"
    const val LIVE_OFFER = "live_offer"
    const val LIVE_ANSWER = "live_answer"
    const val LIVE_STOP = "live_stop"
    const val LIVE_DENIED = "live_denied"

    /** A viewer's phone wants to be told when something moves, or no longer. */
    const val NOTIFY_ON = "notify_on"
    const val NOTIFY_OFF = "notify_off"
    const val NOTIFY_OK = "notify_ok"

    /** Something moved: [Message.name] is the camera's and [Message.data] when, in milliseconds. Repeated until seen. */
    const val MOTION = "motion"
    const val MOTION_SEEN = "motion_seen"

    /** To try the notifications: the camera sends it back after a few seconds. */
    const val NOTIFY_TEST = "notify_test"

    private const val MAX_AGE = 600L

    /**
     * Four digits shown on both phones. They depend on a random value only the camera can read,
     * so somebody else's request cannot be made to show the same number on purpose.
     */
    fun code(camera: ByteArray, viewer: ByteArray, nonce: String): String {
        val hash = sha256(camera + viewer + nonce.unhex())
        val number = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (hash[i].toLong() and 0xff) }
        return "%04d".format(java.util.Locale.ROOT, number % 10000)
    }

    fun filter(publicKey: ByteArray, now: Long = System.currentTimeMillis() / 1000) = JsonObject(
        mapOf(
            "kinds" to JsonArray(listOf(JsonPrimitive(KIND))),
            "#p" to JsonArray(listOf(JsonPrimitive(publicKey.hex()))),
            "since" to JsonPrimitive(now - MAX_AGE),
        ),
    )

    fun seal(from: ByteArray, to: ByteArray, message: Message): Event {
        val json = JsonObject(
            mapOf(
                "v" to JsonPrimitive(1),
                "t" to JsonPrimitive(message.type),
                "n" to JsonPrimitive(message.nonce),
                "name" to JsonPrimitive(message.name),
                "d" to JsonPrimitive(message.data),
            ),
        )
        val content = Nip44.encrypt(json.toString(), Nip44.conversationKey(from, to))
        return Event.create(from, KIND, listOf(listOf("p", to.hex())), content)
    }

    /** Null if the event is not for us, is old, or cannot be decrypted. */
    fun open(event: Event, privateKey: ByteArray, now: Long = System.currentTimeMillis() / 1000): Message? = runCatching {
        val me = Keys.publicKey(privateKey).hex()
        require(event.kind == KIND && listOf("p", me) in event.tags && abs(now - event.createdAt) <= MAX_AGE)
        val text = Nip44.decrypt(event.content, Nip44.conversationKey(privateKey, event.pubkey.unhex()))
        val json = Json.parseToJsonElement(text).jsonObject
        val nonce = json.getValue("n").jsonPrimitive.content
        require(nonce.unhex().size == 16)
        Message(
            type = json.getValue("t").jsonPrimitive.content,
            nonce = nonce,
            name = json.getValue("name").jsonPrimitive.content.take(40),
            data = json["d"]?.jsonPrimitive?.content.orEmpty(),
        )
    }.getOrNull()
}
