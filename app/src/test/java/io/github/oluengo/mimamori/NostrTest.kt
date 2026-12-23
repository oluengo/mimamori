package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.Nip44
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.unhex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Expected values were produced with nostr-tools. */
class NostrTest {
    private fun key(n: Int) = ByteArray(32).also { it[31] = n.toByte() }
    private val pub1 = "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798"
    private val pub2 = "c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5"
    private val conversation = "c41c775356fd92eadc63ff5a0dc1da211b268cbea22316767095b2871ea1412d".unhex()

    @Test fun publicKeys() {
        assertEquals(pub1, Keys.publicKey(key(1)).hex())
        assertEquals(pub2, Keys.publicKey(key(2)).hex())
    }

    @Test fun conversationKeyIsSharedByBothSides() {
        assertArrayEquals(conversation, Nip44.conversationKey(key(1), pub2.unhex()))
        assertArrayEquals(conversation, Nip44.conversationKey(key(2), pub1.unhex()))
    }

    @Test fun nip44Short() {
        val expected = "AgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABee0G5VSK0/9YypIObAtDKfYEAjD35uVkHyB0F4DwrcNaCXlCWZKaArsGrY6M9wnuTMxWfp1RTN9Xga8no+kF5Vsb"
        assertEquals(expected, Nip44.encrypt("a", conversation, key(1)))
        assertEquals("a", Nip44.decrypt(expected, conversation))
    }

    @Test fun nip44LongWithUnicode() {
        val text = "{\"t\":\"pair_request\",\"name\":\"Móvil ñ 日本\"}".repeat(8)
        val expected = "AgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAADuPi8i0LgrKBZxda1d+g0L2DnOgLneBqIW3ceIpoJ+sa8S1oFC+P2AcgIVklnaIxXY8rTwrveKt6eAK6xFHDlEgFjhKz5gLgV8b2ucLJ5xkyHCjFZjI0E/pbBCFXlZkVnZ4hIYxHa53Krq9jVQ5HZ1980NUt5x9rywJ0YeHR48F59OrSJ7NwEFerAyEOS3wWKfNgTUCqanyGN++OQMv62aHcJNrG6KPErh9H5hOnvGviTkcIFlwIiOKFFtNWoOQSpaR2+SyxO6+yI+Oca41N2Xi6VHQSumw1/I6nAC00NyZ/OW+37WwkKj6/Qx/Z6XBK1A64BRcK1VSBeAhDnNnJvkdIn4l5HTmylbbhpZyPjJsV0vyyIEyLpMU/XQDYMZOtVxlX1F3K/i0aC8OW3noDJFUEJAUYDpWhg8i+DyVlUMxpgjSvyJN6lAmLV51StRp1nDZebsz27w+qtuSVpMiGXKzINEBhJS1QzURxh+SgHvN2YiitrUvPqiN37+SObwqIJcqVcIXEKvZphMMYB5BxHuujSGLtXR3LmDqX7q3lXMNhR4Q=="
        assertEquals(expected, Nip44.encrypt(text, conversation, key(3)))
        assertEquals(text, Nip44.decrypt(expected, conversation))
    }

    @Test fun nip44RoundTripAtPaddingEdges() {
        for (size in listOf(1, 31, 32, 33, 64, 65, 256, 257, 320, 321, 1024, 1025, 65535)) {
            val text = "x".repeat(size)
            assertEquals(text, Nip44.decrypt(Nip44.encrypt(text, conversation), conversation))
        }
    }

    @Test(expected = IllegalArgumentException::class) fun nip44RejectsTampering() {
        val bytes = java.util.Base64.getDecoder().decode(Nip44.encrypt("hello", conversation))
        bytes[40] = (bytes[40].toInt() xor 1).toByte()
        Nip44.decrypt(java.util.Base64.getEncoder().encodeToString(bytes), conversation)
    }

    @Test fun nip19() {
        assertEquals("npub10xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqpkge6d", Nip19.npub(pub1.unhex()))
        val profile = Nip19.parse("nostr:nprofile1qyvhwue69uhnzvps9ccnqvfwxycryt33xqen5dpcxcusqgrehen8a7wuhwk9tgrzjh8gwzc8q2dlekedec5djk0js9d3d7qhnq32w7zs")!!
        assertEquals(pub1, profile.publicKey.hex())
        assertEquals(listOf("ws://100.101.102.103:4869"), profile.relays)

        val own = Nip19.parse(Nip19.nprofile(pub2.unhex(), "ws://100.64.0.1:4869"))!!
        assertEquals(pub2, own.publicKey.hex())
        assertEquals(listOf("ws://100.64.0.1:4869"), own.relays)
        assertTrue(Nip19.parse("npub10xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqpkge6d")!!.relays.isEmpty())
        listOf("", "hola", "npub10xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqpkge6dx", "https://example.com/1", "npub1").forEach { assertNull(it, Nip19.parse(it)) }
    }

    @Test fun events() {
        val event = Event.create(key(1), 25050, listOf(listOf("p", pub2)), "hola \"x\"\n", 1798050000)
        assertEquals("a95aed1b312cd1900f3c514e5307e868b9922eff3852c21401b9eac82f4cabbb", event.id)
        assertTrue(event.isValid())
        assertTrue(Event.fromJson(event.toJson()).isValid())
        val foreign = Event(event.id, pub1, 1798050000, 25050, event.tags, event.content, "f69ae03caa48d0787fa0cfb623a47f3642951aa94d901d1f6e1c78380c367f77cb7b6747fb9410b84004413f42b20885c0cb97c0536da217c242e16868a4882f")
        assertTrue(foreign.isValid())
        assertFalse(Event(event.id, pub1, 1798050000, 25050, event.tags, "changed", event.sig).isValid())
    }

    @Test fun pairingMessages() {
        val nonce = "00112233445566778899aabbccddeeff"
        val sealed = Pairing.seal(key(1), pub2.unhex(), Message(Pairing.REQUEST, nonce, "Móvil"))
        val opened = Pairing.open(sealed, key(2))!!
        assertEquals(Pairing.REQUEST, opened.type)
        assertEquals(nonce, opened.nonce)
        assertEquals("Móvil", opened.name)
        assertNull("not for this key", Pairing.open(sealed, key(3)))
        assertNull("too old", Pairing.open(sealed, key(2), now = sealed.createdAt + 601))
    }

    @Test fun pairingCode() {
        val code = Pairing.code(pub1.unhex(), pub2.unhex(), "00".repeat(16))
        assertTrue(code.matches(Regex("\\d{4}")))
        assertEquals(code, Pairing.code(pub1.unhex(), pub2.unhex(), "00".repeat(16)))
        assertNotEquals(code, Pairing.code(pub1.unhex(), pub2.unhex(), "00".repeat(15) + "01"))
    }

    @Test fun tailscaleRange() {
        fun ip(a: Int, b: Int) = byteArrayOf(a.toByte(), b.toByte(), 1, 1)
        assertTrue(Tailscale.isTailscale(ip(100, 64)))
        assertTrue(Tailscale.isTailscale(ip(100, 127)))
        assertFalse(Tailscale.isTailscale(ip(100, 128)))
        assertFalse(Tailscale.isTailscale(ip(100, 63)))
        assertFalse(Tailscale.isTailscale(ip(192, 100)))
    }
}
