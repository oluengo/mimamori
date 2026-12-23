package io.github.oluengo.mimamori.nostr

import java.security.MessageDigest
import java.util.Base64

/** NIP-44 v2 encryption between two Nostr keys. */
object Nip44 {
    private const val MAX = 65535

    fun conversationKey(privateKey: ByteArray, publicKey: ByteArray): ByteArray =
        hmac("nip44-v2".toByteArray(), Keys.sharedX(privateKey, publicKey))

    fun encrypt(text: String, conversationKey: ByteArray, nonce: ByteArray = randomBytes(32)): String {
        val keys = messageKeys(conversationKey, nonce)
        val cipher = chacha20(keys.key, keys.nonce, pad(text.toByteArray()))
        val mac = hmac(keys.mac, nonce, cipher)
        return Base64.getEncoder().encodeToString(byteArrayOf(2) + nonce + cipher + mac)
    }

    /** Throws if the payload is malformed or was tampered with. */
    fun decrypt(payload: String, conversationKey: ByteArray): String {
        require(payload.length in 132..87472) { "bad payload length" }
        val data = Base64.getDecoder().decode(payload)
        require(data.size in 99..65603 && data[0].toInt() == 2) { "unsupported payload" }
        val nonce = data.copyOfRange(1, 33)
        val cipher = data.copyOfRange(33, data.size - 32)
        val keys = messageKeys(conversationKey, nonce)
        require(MessageDigest.isEqual(hmac(keys.mac, nonce, cipher), data.copyOfRange(data.size - 32, data.size))) { "bad mac" }
        val padded = chacha20(keys.key, keys.nonce, cipher)
        val length = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        require(length in 1..MAX && padded.size == 2 + paddedLength(length)) { "bad padding" }
        return String(padded, 2, length, Charsets.UTF_8)
    }

    private class MessageKeys(val key: ByteArray, val nonce: ByteArray, val mac: ByteArray)

    private fun messageKeys(conversationKey: ByteArray, nonce: ByteArray): MessageKeys {
        val t1 = hmac(conversationKey, nonce, byteArrayOf(1))
        val t2 = hmac(conversationKey, t1, nonce, byteArrayOf(2))
        val t3 = hmac(conversationKey, t2, nonce, byteArrayOf(3))
        val okm = t1 + t2 + t3
        return MessageKeys(okm.copyOfRange(0, 32), okm.copyOfRange(32, 44), okm.copyOfRange(44, 76))
    }

    private fun pad(text: ByteArray): ByteArray {
        require(text.size in 1..MAX) { "bad text length" }
        val out = ByteArray(2 + paddedLength(text.size))
        out[0] = (text.size ushr 8).toByte()
        out[1] = text.size.toByte()
        text.copyInto(out, 2)
        return out
    }

    private fun paddedLength(length: Int): Int {
        if (length <= 32) return 32
        val nextPower = Integer.highestOneBit(length - 1) shl 1
        val chunk = if (nextPower <= 256) 32 else nextPower / 8
        return chunk * ((length - 1) / chunk + 1)
    }
}
