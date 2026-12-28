package io.github.oluengo.mimamori

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.oluengo.mimamori.account.CameraInfo
import io.github.oluengo.mimamori.account.Vault
import io.github.oluengo.mimamori.live.Night
import io.github.oluengo.mimamori.nostr.Account
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.ui.Accent
import io.github.oluengo.mimamori.ui.Theme
import io.github.oluengo.mimamori.update.Release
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
    /** Only used by the camera: the account that gets its alerts, or empty. */
    val alerts: String = "",
    /** Only used by the camera: the viewer's phone listens and shows notifications. */
    val notify: Boolean = false,
    /** Only used by the camera: this viewer comes through Tor. */
    val tor: Boolean = false,
    /**
     * A change from Tailscale to Tor, or back, by its date. For the camera, one its viewer has not
     * made yet, or 0; for the viewer, the last one it was told about.
     */
    val move: Long = 0,
    /** Only used by the viewer: where the camera was before, until the new address works. */
    val other: String = "",
    /** Only used by the camera: this person decides everything, also from afar. One at most. */
    val master: Boolean = false,
    /** Only used by the camera: it is a browser. */
    val web: Boolean = false,
    /** Only used by the camera: when a browser was last used, or 0 if it is not known. */
    val seen: Long = 0,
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

    /** The camera also listens in public relays, for browsers. */
    var web: Boolean
        get() = prefs.getBoolean("web", false)
        set(value) = prefs.edit().putBoolean("web", value).apply()

    /** Whether to offer notifications: once, and again after linking a camera. */
    var offerNotify: Boolean
        get() = prefs.getBoolean("offer_notify", true)
        set(value) = prefs.edit().putBoolean("offer_notify", value).apply()

    /** The viewer listens with the app closed, to show notifications. */
    var notify: Boolean
        get() = prefs.getBoolean("notify", false)
        set(value) = prefs.edit().putBoolean("notify", value).apply()

    /** The camera asked last time for a code for Tor. */
    var pairTor: Boolean
        get() = prefs.getBoolean("pair_tor", false)
        set(value) = prefs.edit().putBoolean("pair_tor", value).apply()

    /** Whether the block of Mimamori's own settings was left open. */
    var ownOpen: Boolean
        get() = prefs.getBoolean("own_open", false)
        set(value) = prefs.edit().putBoolean("own_open", value).apply()

    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto_update", false)
        set(value) = prefs.edit().putBoolean("auto_update", value).apply()

    /** The question about updates has been answered, or was not needed. */
    var updateAsked: Boolean
        get() = prefs.getBoolean("update_asked", false)
        set(value) = prefs.edit().putBoolean("update_asked", value).apply()

    /** Before 0.8.0 updates were on unless turned off: whoever had them keeps them, without being asked. */
    fun settleUpdates() {
        if (prefs.contains("auto_update_settled")) return
        val isOld = prefs.contains("mode") || prefs.contains("key_CAMERA") || prefs.contains("key_VIEWER")
        val on = prefs.getBoolean("auto_update", isOld)
        prefs.edit().putBoolean("auto_update", on).putBoolean("update_asked", on).putBoolean("auto_update_settled", true).commit()
    }

    /** The version found last, to tell about it until it is installed. */
    var updateFound: Release?
        get() = prefs.getString("update_found", null)?.split(" ")?.takeIf { it.size in 2..3 }?.let { Release(it[0], it[1], it.getOrNull(2)) }
        set(value) = prefs.edit().putString("update_found", value?.let { listOfNotNull(it.version, it.url, it.sha256).joinToString(" ") }).apply()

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

    /** The viewer's Nostr account. */
    var account: Account?
        get() = secret("account")?.let { Json.parseToJsonElement(it).jsonObject }?.let {
            fun text(key: String) = it[key]?.jsonPrimitive?.content
            Account(text("pubkey").orEmpty(), text("signer"), text("bunker"), text("client"))
        }
        set(value) = saveSecret(
            "account",
            value?.let {
                val values = mapOf("pubkey" to it.pubkey, "signer" to it.signer, "bunker" to it.bunker, "client" to it.clientKey)
                JsonObject(values.filterValues { text -> text != null }.mapValues { entry -> JsonPrimitive(entry.value) }).toString()
            },
        )

    /** Name and picture of the account, as they were last time. */
    var profile: String?
        get() = prefs.getString("profile", null)
        set(value) = prefs.edit().putString("profile", value).apply()

    /** Key made from the backup's password. */
    var vaultKey: Vault.Key?
        get() = secret("vault")?.split(":")?.let { (salt, rounds, key) -> Vault.Key(salt.unhex(), rounds.toInt(), key.unhex()) }
        set(value) = saveSecret("vault", value?.let { "${it.salt.hex()}:${it.rounds}:${it.key.hex()}" })

    /** The camera's address in Tor, without ".onion", and its key. */
    var onion: Pair<String, String>?
        get() = secret("onion")?.split(" ")?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
        set(value) = saveSecret("onion", value?.let { "${it.first} ${it.second}" })

    /** Date of the last copy this phone saved or took, in seconds. */
    var backupAt: Long
        get() = prefs.getLong("backup_at", 0)
        set(value) = prefs.edit().putLong("backup_at", value).apply()

    var backupHash: String
        get() = prefs.getString("backup_hash", "")!!
        set(value) = prefs.edit().putString("backup_hash", value).apply()

    /** Only once this phone's copy is the good one. */
    var backupAuto: Boolean
        get() = prefs.getBoolean("backup_auto", false)
        set(value) = prefs.edit().putBoolean("backup_auto", value).apply()

    /** Last known settings and people of a camera. */
    fun cameraInfo(camera: String): CameraInfo? =
        prefs.getString("info_$camera", null)?.let { runCatching { CameraInfo.parse(Json.parseToJsonElement(it)) }.getOrNull() }

    fun saveCameraInfo(camera: String, info: CameraInfo) = prefs.edit().putString("info_$camera", info.toJson().toString()).apply()

    private fun secret(slot: String): String? =
        prefs.getString(slot, null)?.let { runCatching { String(decrypt(it.unhex())) }.getOrNull() }

    private fun saveSecret(slot: String, value: String?) =
        prefs.edit().putString(slot, value?.let { encrypt(it.toByteArray()).hex() }).apply()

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
            Peer(text("pubkey"), text("name"), text("relay"), permissions, text("alerts"), text("notify") == "true", text("tor") == "true", text("move").toLongOrNull() ?: 0, text("other"), text("master") == "true", text("web") == "true", text("seen").toLongOrNull() ?: 0)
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
                        "alerts" to JsonPrimitive(it.alerts),
                        "notify" to JsonPrimitive(it.notify),
                        "tor" to JsonPrimitive(it.tor),
                        "move" to JsonPrimitive(it.move),
                        "other" to JsonPrimitive(it.other),
                        "master" to JsonPrimitive(it.master),
                        "web" to JsonPrimitive(it.web),
                        "seen" to JsonPrimitive(it.seen),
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
