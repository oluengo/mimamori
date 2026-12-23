package io.github.oluengo.mimamori.nostr

import fr.acinq.secp256k1.Secp256k1
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private val random = SecureRandom()

fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

fun String.unhex(): ByteArray {
    require(length % 2 == 0) { "odd hex length" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

fun hmac(key: ByteArray, vararg data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        data.forEach { update(it) }
        doFinal()
    }

object Keys {
    fun generate(): ByteArray {
        while (true) {
            val key = randomBytes(32)
            if (Secp256k1.secKeyVerify(key)) return key
        }
    }

    /** x-only public key (32 bytes), as Nostr uses it. */
    fun publicKey(privateKey: ByteArray): ByteArray =
        Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(privateKey)).copyOfRange(1, 33)

    /** Raw x coordinate of the shared point, not hashed (what NIP-44 needs). */
    fun sharedX(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        val point = Secp256k1.pubKeyTweakMul(byteArrayOf(2) + publicKey, privateKey)
        return Secp256k1.pubKeyCompress(point).copyOfRange(1, 33)
    }

    fun sign(hash: ByteArray, privateKey: ByteArray): ByteArray =
        Secp256k1.signSchnorr(hash, privateKey, randomBytes(32))

    fun verify(signature: ByteArray, hash: ByteArray, publicKey: ByteArray): Boolean =
        runCatching { Secp256k1.verifySchnorr(signature, hash, publicKey) }.getOrDefault(false)
}
