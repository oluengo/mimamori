package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.account.People
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MasterTest {
    private val a = Peer("aa".repeat(32), "A", permissions = setOf(Permission.WATCH), alerts = "x", notify = true)
    private val b = Peer("bb".repeat(32), "B", permissions = setOf(Permission.FULL))
    private val web = Peer("cc".repeat(32), "Web", permissions = setOf(Permission.FULL), web = true)
    private val all = listOf(a, b, web)

    @Test fun thereIsOnlyOne() {
        assertFalse(all.any { all.isMaster(it.pubkey) })
        val first = all.withMaster(a.pubkey)
        assertTrue(first.isMaster(a.pubkey) && first[0].permissions == setOf(Permission.FULL))
        assertEquals(listOf(b.pubkey), first.withMaster(b.pubkey).filter { it.master }.map { it.pubkey })
    }

    @Test fun browsersCannotBe() {
        assertEquals(all, all.withMaster(web.pubkey))
        assertFalse(listOf(web.copy(master = true)).isMaster(web.pubkey))
    }

    @Test fun onlyTheMasterManages() {
        val people = all.withMaster(a.pubkey)
        val less = b.copy(name = "Bea", permissions = emptySet())
        assertEquals(people, people.changedBy(b.pubkey, less))
        assertEquals(people, people.removedBy(b.pubkey, web.pubkey))
        assertEquals(less, people.changedBy(a.pubkey, less)[1])
        assertEquals(listOf(a.pubkey, web.pubkey), people.removedBy(a.pubkey, b.pubkey).map { it.pubkey })
        // Nor can it name another one, whatever its phone says.
        assertFalse(people.changedBy(a.pubkey, b.copy(master = true)).isMaster(b.pubkey))
    }

    @Test fun theMasterCannotTouchItself() {
        val people = all.withMaster(a.pubkey)
        assertEquals(people, people.removedBy(a.pubkey, a.pubkey))
        assertEquals(people, people.changedBy(a.pubkey, a.copy(permissions = emptySet())))
        // On the camera's phone its name can change, but not what it can do.
        val changed = people.changed(people[0].copy(name = "Ana", permissions = emptySet()))[0]
        assertEquals("Ana" to setOf(Permission.FULL), changed.name to changed.permissions)
        assertTrue(changed.master && changed.notify && changed.alerts == "x")
    }

    @Test fun travels() {
        val master = Peer(a.pubkey, "A", permissions = setOf(Permission.FULL), tor = true, move = 5, master = true)
        assertEquals(listOf(master), People.parse(People.toJson(listOf(master))))
    }
}
