package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.nostr.Zaps
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZapsTest {
    @Test fun theInvoiceMustAskForTheChosenAmount() {
        assertTrue(Zaps.matches("lnbc10u1pabc", 1000))
        assertTrue(Zaps.matches("LNBC1M1PABC", 100_000))
        assertTrue(Zaps.matches("lnbc1000n1pabc", 100))
        assertTrue(Zaps.matches("lnbc50000000p1pabc", 5000))
        assertFalse(Zaps.matches("lnbc100u1pabc", 1000))
        assertFalse(Zaps.matches("lnbc1pabc", 1000))
        assertFalse(Zaps.matches("lntb10u1pabc", 1000))
        assertFalse(Zaps.matches("", 1000))
    }
}
