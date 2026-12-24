package io.github.oluengo.mimamori

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.oluengo.mimamori.live.Night
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.ui.Accent
import io.github.oluengo.mimamori.ui.Theme
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.unhex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Mode { CAMERA, VIEWER }

/** The other phone of a link. [relay] is only used by the viewer, to find its camera. */
data class Peer(
    val pubkey: String,
    val name: String,
    val relay: String = "",
    /** Only used by the camera, for its viewers. */
    val permissions: Set<Permission> = emptySet(),
)

/** Settings of this phone. Nostr keys are encrypted with a key held by the Android Keystore. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("mimamori", Context.MODE_PRIVATE)

    var mode: Mode?
        get() = prefs.getString("mode", null)?.let { name -> Mode.entries.find { it.name == name } }
        set(value) = prefs.edit().putString("mode", value?.name).apply()

    /** Whether the camera should be running; false after stopping it by hand. */
    var cameraOn: Boolean
        get() = prefs.getBoolean("camera_on", true)
        set(value) = prefs.edit().putBoolean("camera_on", value).apply()

    /** Keeping watch: records when something moves. */
    var armed: Boolean
        get() = prefs.getBoolean("armed", false)
        set(value) = prefs.edit().putBoolean("armed", value).apply()

    /** 480, 720 or 1080. */
    var lines: Int
        get() = prefs.getInt("lines", 720)
        set(value) = prefs.edit().putInt("lines", value).apply()

    /** From 1 to 10. */
    var sensitivity: Int
        get() = prefs.getInt("sensitivity", 6)
        set(value) = prefs.edit().putInt("sensitivity", value).apply()

    /** Squares of an 8 x 8 grid where movement does not count, one bit each. */
    var ignoredZone: Long
        get() = prefs.getLong("ignored_zone", 0)
        set(value) = prefs.edit().putLong("ignored_zone", value).apply()

    var night: Night
        get() = prefs.getString("night", null)?.let { name -> Night.entries.find { it.name == name } } ?: Night.AUTO
        set(value) = prefs.edit().putString("night", value.name).apply()

    var theme: Theme
        get() = prefs.getString("theme", null)?.let { name -> Theme.entries.find { it.name == name } } ?: Theme.AUTO
        set(value) = prefs.edit().putString("theme", value.name).apply()

    var accent: Accent
        get() = prefs.getString("accent", null)?.let { name -> Accent.entries.find { it.name == name } } ?: Accent.BLUE
        set(value) = prefs.edit().putString("accent", value.name).apply()

    /** Null for the phone's. Only used before Android 13, which keeps it itself. */
    var language: String?
        get() = prefs.getString("language", null)
        set(value) = prefs.edit().putString("language", value).apply()

    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto_update", true)
        set(value) = prefs.edit().putBoolean("auto_update", value).apply()

    var updateCheckedAt: Long
        get() = prefs.getLong("update_checked_at", 0)
        set(value) = prefs.edit().putLong("update_checked_at", value).apply()

    var cameraName: String
        get() = prefs.getString("camera_name", null) ?: Build.MODEL
        set(value) = prefs.edit().putString("camera_name", value).apply()

    /** Viewers approved by this camera. */
    var viewers: List<Peer>
        get() = peers("viewers")
        set(value) = savePeers("viewers", value)

    /** Cameras this viewer is linked to. */
    var cameras: List<Peer>
        get() = peers("cameras")
        set(value) = savePeers("cameras", value)

    /** Private key of a mode, created the first time. */
    fun privateKey(mode: Mode): ByteArray {
        val slot = "key_${mode.name}"
        prefs.getString(slot, null)?.let { return decrypt(it.unhex()) }
        return Keys.generate().also { prefs.edit().putString(slot, encrypt(it).hex()).commit() }
    }

    private fun peers(slot: String): List<Peer> = runCatching {
        Json.parseToJsonElement(prefs.getString(slot, "[]")!!).jsonArray.map {
            val peer = it.jsonObject
            fun text(key: String) = peer[key]?.jsonPrimitive?.content.orEmpty()
            // Viewers linked before permissions existed could do everything.
            val permissions = if ("can" in peer) Permission.parse(text("can")) else setOf(Permission.FULL)
            Peer(text("pubkey"), text("name"), text("relay"), permissions)
        }
    }.getOrDefault(emptyList())

    private fun savePeers(slot: String, peers: List<Peer>) {
        val json = JsonArray(
            peers.map {
                JsonObject(
                    mapOf(
                        "pubkey" to JsonPrimitive(it.pubkey),
                        "name" to JsonPrimitive(it.name),
                        "relay" to JsonPrimitive(it.relay),
                        "can" to JsonPrimitive(Permission.text(it.permissions)),
                    ),
                )
            },
        )
        prefs.edit().putString(slot, json.toString()).apply()
    }

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    private fun encrypt(data: ByteArray): ByteArray = Cipher.getInstance(AES).run {
        init(Cipher.ENCRYPT_MODE, wrappingKey())
        iv + doFinal(data)
    }

    private fun decrypt(data: ByteArray): ByteArray = Cipher.getInstance(AES).run {
        init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, data, 0, 12))
        doFinal(data, 12, data.size - 12)
    }

    private companion object {
        const val ALIAS = "mimamori"
        const val AES = "AES/GCM/NoPadding"
    }
}
