package io.github.oluengo.mimamori.nostr

/** Bech32 encoding of keys (npub) and of a key with its relay (nprofile). */
object Nip19 {
    class Profile(val publicKey: ByteArray, val relays: List<String>)

    private const val ALPHABET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    fun npub(publicKey: ByteArray): String = encode("npub", publicKey)

    fun nprofile(publicKey: ByteArray, relay: String): String {
        val url = relay.toByteArray(Charsets.US_ASCII)
        require(url.size < 256)
        return encode("nprofile", byteArrayOf(0, 32) + publicKey + byteArrayOf(1, url.size.toByte()) + url)
    }

    /** A public key in hex, from hex or npub. */
    fun key(text: String): String? =
        text.trim().takeIf { Regex("[0-9a-f]{64}").matches(it) } ?: parse(text)?.publicKey?.hex()

    /** Accepts npub or nprofile, with or without "nostr:". Null if it is neither. */
    fun parse(text: String): Profile? = runCatching {
        val (prefix, data) = decode(text.trim().removePrefix("nostr:"))
        when (prefix) {
            "npub" -> Profile(data.also { require(it.size == 32) }, emptyList())
            "nprofile" -> {
                var key: ByteArray? = null
                val relays = mutableListOf<String>()
                var i = 0
                while (i + 2 <= data.size) {
                    val length = data[i + 1].toInt() and 0xff
                    require(i + 2 + length <= data.size)
                    val value = data.copyOfRange(i + 2, i + 2 + length)
                    if (data[i].toInt() == 0 && length == 32) key = value
                    if (data[i].toInt() == 1) relays += String(value, Charsets.US_ASCII)
                    i += 2 + length
                }
                Profile(requireNotNull(key), relays)
            }
            else -> null
        }
    }.getOrNull()

    private fun encode(prefix: String, data: ByteArray): String {
        val words = regroup(data.map { it.toInt() and 0xff }, 8, 5, true)
        val check = polymod(expand(prefix) + words + List(6) { 0 }) xor 1
        val sum = (0 until 6).map { (check ushr (5 * (5 - it))) and 31 }
        return prefix + "1" + (words + sum).map { ALPHABET[it] }.joinToString("")
    }

    private fun decode(text: String): Pair<String, ByteArray> {
        require(text == text.lowercase() || text == text.uppercase())
        val lower = text.lowercase()
        val split = lower.lastIndexOf('1')
        require(split > 0 && lower.length - split > 6)
        val prefix = lower.substring(0, split)
        val words = lower.substring(split + 1).map { c -> ALPHABET.indexOf(c).also { require(it >= 0) } }
        require(polymod(expand(prefix) + words) == 1) { "bad checksum" }
        return prefix to regroup(words.dropLast(6), 5, 8, false).map { it.toByte() }.toByteArray()
    }

    private fun expand(prefix: String) = prefix.map { it.code ushr 5 } + 0 + prefix.map { it.code and 31 }

    private fun polymod(values: List<Int>): Int {
        val generator = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if ((top ushr i) and 1 == 1) chk = chk xor generator[i]
        }
        return chk
    }

    private fun regroup(input: List<Int>, from: Int, to: Int, pad: Boolean): List<Int> {
        var acc = 0
        var bits = 0
        val out = mutableListOf<Int>()
        for (value in input) {
            acc = ((acc shl from) or value) and 0xfff
            bits += from
            while (bits >= to) {
                bits -= to
                out += (acc ushr bits) and ((1 shl to) - 1)
            }
        }
        if (pad) {
            if (bits > 0) out += (acc shl (to - bits)) and ((1 shl to) - 1)
        } else {
            require(bits < from && acc and ((1 shl bits) - 1) == 0)
        }
        return out
    }
}
