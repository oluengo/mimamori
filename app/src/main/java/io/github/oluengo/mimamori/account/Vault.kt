package io.github.oluengo.mimamori.account

import io.github.oluengo.mimamori.nostr.randomBytes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional password for the backup, under the account's own encryption: PBKDF2-SHA256 and
 * AES-256-GCM, which every browser has too.
 */
object Vault {
    private const val ROUNDS = 600_000

    /** What stays on this phone, so that it does not ask for the password on every save. */
    class Key(val salt: ByteArray, val rounds: Int, val key: ByteArray)

    /** Slow on purpose; not for the main thread. */
    fun key(password: String, salt: ByteArray = randomBytes(16), rounds: Int = ROUNDS): Key {
        val spec = PBEKeySpec(password.toCharArray(), salt, rounds, 256)
        return Key(salt, rounds, SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded)
    }

    fun lock(text: String, key: Key): String {
        val iv = randomBytes(12)
        val data = cipher(Cipher.ENCRYPT_MODE, key.key, iv).doFinal(text.toByteArray())
        val lock = JsonObject(
            mapOf(
                "kdf" to JsonPrimitive("pbkdf2-sha256"),
                "rounds" to JsonPrimitive(key.rounds),
                "salt" to encode(key.salt),
                "iv" to encode(iv),
                "data" to encode(data),
            ),
        )
        return JsonObject(mapOf("v" to JsonPrimitive(1), "lock" to lock)).toString()
    }

    fun isLocked(text: String) = "lock" in Json.parseToJsonElement(text).jsonObject

    /** Null if the password is wrong. */
    fun unlock(text: String, password: String): Pair<String, Key>? = runCatching {
        val lock = Json.parseToJsonElement(text).jsonObject.getValue("lock").jsonObject
        fun bytes(name: String) = Base64.getDecoder().decode(lock.getValue(name).jsonPrimitive.content)
        val rounds = lock.getValue("rounds").jsonPrimitive.int.also { require(it in 1..5_000_000) }
        val key = key(password, bytes("salt"), rounds)
        String(cipher(Cipher.DECRYPT_MODE, key.key, bytes("iv")).doFinal(bytes("data"))) to key
    }.getOrNull()

    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }

    private fun encode(data: ByteArray) = JsonPrimitive(Base64.getEncoder().encodeToString(data))
}
