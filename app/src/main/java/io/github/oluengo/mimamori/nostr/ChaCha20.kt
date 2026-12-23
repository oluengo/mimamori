package io.github.oluengo.mimamori.nostr

/** RFC 8439 ChaCha20 with the counter starting at 0. Encrypting and decrypting are the same. */
fun chacha20(key: ByteArray, nonce: ByteArray, input: ByteArray): ByteArray {
    require(key.size == 32 && nonce.size == 12)
    fun le(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8) or
        ((b[i + 2].toInt() and 0xff) shl 16) or ((b[i + 3].toInt() and 0xff) shl 24)

    val state = IntArray(16)
    state[0] = 0x61707865; state[1] = 0x3320646e; state[2] = 0x79622d32; state[3] = 0x6b206574
    for (i in 0 until 8) state[4 + i] = le(key, i * 4)
    for (i in 0 until 3) state[13 + i] = le(nonce, i * 4)

    val out = ByteArray(input.size)
    val x = IntArray(16)
    fun quarter(a: Int, b: Int, c: Int, d: Int) {
        x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(16)
        x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(12)
        x[a] += x[b]; x[d] = (x[d] xor x[a]).rotateLeft(8)
        x[c] += x[d]; x[b] = (x[b] xor x[c]).rotateLeft(7)
    }
    var pos = 0
    while (pos < input.size) {
        state.copyInto(x)
        repeat(10) {
            quarter(0, 4, 8, 12); quarter(1, 5, 9, 13); quarter(2, 6, 10, 14); quarter(3, 7, 11, 15)
            quarter(0, 5, 10, 15); quarter(1, 6, 11, 12); quarter(2, 7, 8, 13); quarter(3, 4, 9, 14)
        }
        for (i in 0 until minOf(64, input.size - pos)) {
            val word = x[i / 4] + state[i / 4]
            out[pos + i] = (input[pos + i].toInt() xor (word ushr (8 * (i % 4)))).toByte()
        }
        state[12]++
        pos += 64
    }
    return out
}
