package io.github.oluengo.mimamori.nostr

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** A signed Nostr event (NIP-01). */
class Event(
    val id: String,
    val pubkey: String,
    val createdAt: Long,
    val kind: Int,
    val tags: List<List<String>>,
    val content: String,
    val sig: String,
) {
    fun isValid(): Boolean = runCatching {
        val hash = hash(pubkey, createdAt, kind, tags, content)
        hash.hex() == id && Keys.verify(sig.unhex(), hash, pubkey.unhex())
    }.getOrDefault(false)

    fun toJson() = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "pubkey" to JsonPrimitive(pubkey),
            "created_at" to JsonPrimitive(createdAt),
            "kind" to JsonPrimitive(kind),
            "tags" to tagsJson(tags),
            "content" to JsonPrimitive(content),
            "sig" to JsonPrimitive(sig),
        ),
    )

    fun signed(sig: String) = Event(id, pubkey, createdAt, kind, tags, content, sig)

    companion object {
        /** For somebody else to sign. */
        fun unsigned(pubkey: String, kind: Int, tags: List<List<String>>, content: String, createdAt: Long) =
            Event(hash(pubkey, createdAt, kind, tags, content).hex(), pubkey, createdAt, kind, tags, content, "")

        fun create(
            privateKey: ByteArray,
            kind: Int,
            tags: List<List<String>>,
            content: String,
            createdAt: Long = System.currentTimeMillis() / 1000,
        ): Event {
            val pubkey = Keys.publicKey(privateKey).hex()
            val hash = hash(pubkey, createdAt, kind, tags, content)
            return Event(hash.hex(), pubkey, createdAt, kind, tags, content, Keys.sign(hash, privateKey).hex())
        }

        fun fromJson(json: JsonObject) = Event(
            id = json.getValue("id").jsonPrimitive.content,
            pubkey = json.getValue("pubkey").jsonPrimitive.content,
            createdAt = json.getValue("created_at").jsonPrimitive.long,
            kind = json.getValue("kind").jsonPrimitive.int,
            tags = json.getValue("tags").jsonArray.map { tag -> tag.jsonArray.map { it.jsonPrimitive.content } },
            content = json.getValue("content").jsonPrimitive.content,
            sig = json.getValue("sig").jsonPrimitive.content,
        )

        private fun tagsJson(tags: List<List<String>>) = JsonArray(tags.map { tag -> JsonArray(tag.map(::JsonPrimitive)) })

        private fun hash(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String) = sha256(
            JsonArray(
                listOf(JsonPrimitive(0), JsonPrimitive(pubkey), JsonPrimitive(createdAt), JsonPrimitive(kind), tagsJson(tags), JsonPrimitive(content)),
            ).toString().toByteArray(),
        )
    }
}
