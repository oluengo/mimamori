package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.account.People
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowsersTest {
    private val day = 24 * 60 * 60_000L
    private val now = 1_800_000_000_000
    private val phone = Peer("aa".repeat(32), "Phone")
    private val web = Peer("bb".repeat(32), "Chrome", web = true, seen = now)
    private val all = listOf(phone, web)

    @Test fun onlyBrowsersExpire() {
        assertTrue(all.approved(web.pubkey, now + 30 * day))
        assertFalse(all.approved(web.pubkey, now + 30 * day + 1))
        assertTrue(all.approved(phone.pubkey, now + 999 * day))
        assertFalse(all.approved("cc".repeat(32), now))
    }

    @Test fun beingUsedCountsAgain() {
        assertSame(all, all.seen(web.pubkey, now + 60_000))
        assertSame(all, all.seen(phone.pubkey, now + 9 * day))
        assertEquals(now + 20 * day, all.seen(web.pubkey, now + 20 * day)[1].seen)
    }

    @Test fun thoseFromBeforeBeginNow() {
        val old = listOf(phone, web.copy(seen = 0))
        assertTrue(old.approved(web.pubkey, now))
        assertEquals(listOf(phone, web), old.seen(null, now))
        assertSame(all, all.seen(null, now + day))
    }

    @Test fun travels() = assertEquals(listOf(web), People.parse(People.toJson(listOf(web))).map { it.copy(permissions = web.permissions) })
}
