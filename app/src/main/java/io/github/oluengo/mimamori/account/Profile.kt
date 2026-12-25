package io.github.oluengo.mimamori.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.Relay
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import java.io.File

/** Name and picture an account has published (kind 0). Only to show them. */
data class Profile(val name: String, val picture: String) {
    /** The picture, from this phone if it was already here. Null if there is none or it cannot be shown. */
    suspend fun image(context: Context): Bitmap? = withContext(Dispatchers.IO) {
        if (!picture.startsWith("https://") && !picture.startsWith("http://")) return@withContext null
        val folder = File(context.cacheDir, "avatar")
        val file = File(folder, sha256(picture.toByteArray()).hex())
        runCatching {
            if (!file.exists()) {
                val data = Relay.client.newCall(Request.Builder().url(picture).build()).execute().use { answer ->
                    val source = answer.body!!.source()
                    // One byte more than allowed is enough to know that it is too much.
                    check(answer.isSuccessful && !source.request(MOST + 1)) { "HTTP ${answer.code}, or too big" }
                    source.readByteArray()
                }
                folder.deleteRecursively()
                folder.mkdirs()
                file.writeBytes(data)
            }
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            var smaller = 1
            while (minOf(size.outWidth, size.outHeight) / (smaller * 2) >= 160) smaller *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = smaller })
        }.onFailure { Log.w("Mimamori", "Cannot bring the picture", it) }.getOrNull()
    }

    companion object {
        private const val MOST = 8L * 1024 * 1024

        /** Null if it has none, or without network. */
        suspend fun find(pubkey: String): Profile? {
            val relays = (Net.outbox(pubkey).orEmpty() + Net.defaults).distinct()
            val event = Net.query(relays, Net.filter(listOf(0), pubkey))
                ?.filter { it.pubkey == pubkey && it.kind == 0 }?.maxByOrNull { it.createdAt } ?: return null
            return parse(event.content)
        }

        fun parse(content: String): Profile? = runCatching {
            val json = Json.parseToJsonElement(content).jsonObject
            fun text(key: String) = (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            Profile(text("display_name").ifEmpty { text("name") }.take(60), text("picture"))
        }.getOrNull()

        /** The one known from last time. */
        fun known(store: Store): Profile? = store.profile?.let(::parse)

        fun keep(store: Store, profile: Profile) {
            store.profile = JsonObject(mapOf("name" to JsonPrimitive(profile.name), "picture" to JsonPrimitive(profile.picture))).toString()
        }
    }
}
