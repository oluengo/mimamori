package io.github.oluengo.mimamori.nostr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.security.SecureRandom

/** Private messages (NIP-17, NIP-59): relays see neither the sender, nor the text, nor the exact time. */
object GiftWrap {
    private const val TWO_DAYS = 2 * 24 * 3600
    private val random = SecureRandom()

    fun wrap(from: ByteArray, to: ByteArray, text: String, now: Long = System.currentTimeMillis() / 1000): Event {
        val message = Event.unsigned(Keys.publicKey(from).hex(), 14, listOf(listOf("p", to.hex())), text, now)
        val seal = Event.create(from, 13, emptyList(), encrypt(from, to, JsonObject(message.toJson() - "sig")), earlier(now))
        val once = Keys.generate()
        return Event.create(once, 1059, listOf(listOf("p", to.hex())), encrypt(once, to, seal.toJson()), earlier(now))
    }

    /** The message inside, or null if it is not for this key or the sender is false. */
    fun open(wrap: Event, privateKey: ByteArray): Event? = runCatching {
        require(wrap.kind == 1059 && wrap.isValid())
        val seal = Event.fromJson(decrypt(privateKey, wrap))
        require(seal.kind == 13 && seal.isValid())
        val message = decrypt(privateKey, seal)
        Event.fromJson(JsonObject(message + ("sig" to kotlinx.serialization.json.JsonPrimitive("")))).also { require(it.pubkey == seal.pubkey) }
    }.getOrNull()

    private fun encrypt(from: ByteArray, to: ByteArray, json: JsonObject) = Nip44.encrypt(json.toString(), Nip44.conversationKey(from, to))

    private fun decrypt(privateKey: ByteArray, event: Event) =
        Json.parseToJsonElement(Nip44.decrypt(event.content, Nip44.conversationKey(privateKey, event.pubkey.unhex()))).jsonObject

    private fun earlier(now: Long) = now - random.nextInt(TWO_DAYS)
}
