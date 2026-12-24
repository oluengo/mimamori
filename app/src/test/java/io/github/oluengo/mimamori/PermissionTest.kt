package io.github.oluengo.mimamori

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionTest {
    @Test fun savedAndReadBack() {
        for (set in listOf(emptySet(), setOf(Permission.NIGHT, Permission.WATCH), Permission.entries.toSet())) {
            assertEquals(set, Permission.parse(Permission.text(set)))
        }
    }

    @Test fun unknownTextGivesNothing() {
        assertTrue(Permission.parse("").isEmpty())
        assertEquals(setOf(Permission.CLIPS), Permission.parse("ROOT,CLIPS, FULL,full"))
    }

    @Test fun fullIncludesTheRest() {
        assertTrue(Permission.entries.all { setOf(Permission.FULL).allows(it) })
        assertFalse(setOf(Permission.WATCH, Permission.NIGHT, Permission.CLIPS).allows(Permission.FULL))
        assertFalse(emptySet<Permission>().allows(Permission.WATCH))
    }
}
