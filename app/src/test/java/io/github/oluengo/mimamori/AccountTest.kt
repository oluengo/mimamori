package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.account.CameraInfo
import io.github.oluengo.mimamori.account.Snapshot
import io.github.oluengo.mimamori.account.Vault
import io.github.oluengo.mimamori.nostr.BunkerAddress
import io.github.oluengo.mimamori.nostr.GiftWrap
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.unhex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTest {
    private val camera = Keys.generate()
    private val owner = Keys.generate()

    @Test fun alertsHideTheSender() {
        val wrap = GiftWrap.wrap(camera, Keys.publicKey(owner), "Salon: movement", now = 1_800_000_000)
        assertTrue(wrap.isValid() && wrap.kind == 1059)
        assertFalse(wrap.pubkey == Keys.publicKey(camera).hex())
        assertTrue(wrap.createdAt in 1_800_000_000 - 2 * 24 * 3600..1_800_000_000)
        val message = GiftWrap.open(wrap, owner)!!
        assertEquals(listOf(14, "Salon: movement", Keys.publicKey(camera).hex(), 1_800_000_000L), listOf(message.kind, message.content, message.pubkey, message.createdAt))
        assertNull(GiftWrap.open(wrap, Keys.generate()))
    }

    @Test fun thePasswordOpensTheCopy() {
        val locked = Vault.lock("links", Vault.key("correct horse", rounds = 1000))
        assertTrue(Vault.isLocked(locked) && "links" !in locked)
        assertNull(Vault.unlock(locked, "wrong horse"))
        val (text, key) = Vault.unlock(locked, "correct horse")!!
        assertEquals("links", text)
        // The key kept from unlocking works for the next save.
        assertEquals("more", Vault.unlock(Vault.lock("more", key), "correct horse")!!.first)
    }

    @Test fun theCopyComesBackWhole() {
        val a = Peer(Keys.publicKey(camera).hex(), "Salon \"1\"", "ws://100.64.0.1:4869")
        val b = Peer(Keys.publicKey(owner).hex(), "Door", "ws://100.64.0.2:4869")
        val people = listOf(Peer("ab".repeat(32), "Anna", permissions = setOf(Permission.WATCH, Permission.CLIPS)))
        val copy = Snapshot(listOf(a, b), mapOf(a.pubkey to CameraInfo(mapOf("lines" to "480", "night" to "ON"), people)), "DARK", "GREEN")
        assertEquals(copy, Snapshot.parse(copy.toString()))
        assertFalse(Vault.isLocked(copy.toString()))
        assertNull(Snapshot.parse("[]"))
    }

    @Test fun readsBunkerAddresses() {
        val key = Keys.publicKey(owner)
        val address = BunkerAddress.parse(" bunker://${key.hex()}?relay=wss%3A%2F%2Frelay.one&relay=wss://relay.two&secret=abc ")!!
        assertEquals(BunkerAddress(key.hex(), listOf("wss://relay.one", "wss://relay.two"), "abc"), address)
        assertEquals(address.copy(secret = null), BunkerAddress.parse(address.withoutSecret()))
        assertEquals(key.hex(), BunkerAddress.parse("bunker://${Nip19.npub(key)}?relay=wss://r.x")!!.signer)
        assertNull(BunkerAddress.parse("bunker://${key.hex()}"))
        assertNull(BunkerAddress.parse("https://example.com"))
    }

    /** The same values are in the web viewer's tests. */
    @Test fun agreesWithTheWebViewer() {
        val code = Pairing.code(
            "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798".unhex(),
            "c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5".unhex(),
            "000102030405060708090a0b0c0d0e0f",
        )
        assertEquals("9610", code)
        val locked = """{"v":1,"lock":{"kdf":"pbkdf2-sha256","rounds":1000,"salt":"BwcHBwcHBwcHBwcHBwcHBw==","iv":"CQkJCQkJCQkJCQkJ","data":"3eVlJ9SBPEZPg1kgReF0bcpqhZzS/v1eOQ=="}}"""
        assertEquals("vínculos", Vault.unlock(locked, "contraseña larga")!!.first)
    }
}
