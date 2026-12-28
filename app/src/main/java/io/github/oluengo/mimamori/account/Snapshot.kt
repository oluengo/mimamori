package io.github.oluengo.mimamori.account

import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.live.CameraStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The people of a camera, as they travel and are kept. */
object People {
    fun toJson(people: List<Peer>) = JsonArray(
        people.map {
            JsonObject(
                mapOf("pubkey" to JsonPrimitive(it.pubkey), "name" to JsonPrimitive(it.name), "can" to JsonPrimitive(Permission.text(it.permissions)),
                    "tor" to JsonPrimitive(it.tor), "move" to JsonPrimitive(it.move), "master" to JsonPrimitive(it.master), "web" to JsonPrimitive(it.web), "seen" to JsonPrimitive(it.seen),
                ),
            )
        },
    )

    fun parse(json: JsonElement?): List<Peer> = (json as? JsonArray).orEmpty().take(50).mapNotNull {
        runCatching {
            fun text(key: String) = it.jsonObject.getValue(key).jsonPrimitive.content
            require(Regex("[0-9a-f]{64}").matches(text("pubkey")))
            fun more(key: String) = it.jsonObject[key]?.jsonPrimitive?.content.orEmpty()
            Peer(
                text("pubkey"), text("name").take(40), permissions = Permission.parse(text("can")),
                tor = more("tor") == "true", move = more("move").toLongOrNull() ?: 0, master = more("master") == "true", web = more("web") == "true", seen = more("seen").toLongOrNull() ?: 0,
            )
        }.getOrNull()
    }
}

/** What is known of a camera's settings and people, to give them to another one. */
data class CameraInfo(val settings: Map<String, String>, val people: List<Peer>) {
    fun toJson() = JsonObject(mapOf("settings" to JsonObject(settings.mapValues { JsonPrimitive(it.value) }), "people" to People.toJson(people)))

    companion object {
        fun of(status: CameraStatus, people: List<Peer>) = CameraInfo(
            mapOf(
                "lines" to status.lines.toString(),
                "sens" to status.sensitivity.toString(),
                "zone" to status.ignoredZone.toULong().toString(16),
                "night" to status.night.name,
                "web" to (status.web == true).toString(),
            ),
            // When each browser was used changes all the time, and is of no use in a copy.
            people.map { it.copy(seen = 0) },
        )

        fun parse(json: JsonElement): CameraInfo = CameraInfo(
            json.jsonObject["settings"]?.jsonObject.orEmpty().mapValues { it.value.jsonPrimitive.content },
            People.parse(json.jsonObject["people"]),
        )
    }
}

/** Everything the backup keeps. No videos, and no private keys. */
data class Snapshot(val cameras: List<Peer>, val info: Map<String, CameraInfo>, val theme: String, val accent: String) {
    override fun toString() = JsonObject(
        mapOf(
            "v" to JsonPrimitive(1),
            "theme" to JsonPrimitive(theme),
            "accent" to JsonPrimitive(accent),
            "cameras" to JsonArray(
                cameras.map {
                    val base = mapOf("pubkey" to JsonPrimitive(it.pubkey), "name" to JsonPrimitive(it.name), "relay" to JsonPrimitive(it.relay))
                    JsonObject(base + info[it.pubkey]?.toJson().orEmpty())
                },
            ),
        ),
    ).toString()

    companion object {
        fun parse(text: String): Snapshot? = runCatching {
            val json = Json.parseToJsonElement(text).jsonObject
            fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content.orEmpty()
            val cameras = json.getValue("cameras").jsonArray.map { it.jsonObject }
            Snapshot(
                cameras.map { Peer(it.text("pubkey"), it.text("name"), it.text("relay")) },
                cameras.filter { "settings" in it }.associate { it.text("pubkey") to CameraInfo.parse(it) },
                json.text("theme"),
                json.text("accent"),
            )
        }.getOrNull()
    }
}
