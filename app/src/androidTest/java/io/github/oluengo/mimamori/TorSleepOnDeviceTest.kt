package io.github.oluengo.mimamori

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.oluengo.mimamori.tor.Tor
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetSocketAddress
import java.net.Socket

/** The real Tor, put to sleep and woken up: it listens on another port each time. */
@RunWith(AndroidJUnit4::class)
class TorSleepOnDeviceTest {
    private val who = Any()

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waits(seconds: Int, condition: () -> Boolean): Boolean {
        repeat(seconds * 10) {
            if (condition()) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun listens(port: Int) = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 2000) } }.isSuccess

    @After fun reset() {
        onMain { Tor.leave(who) }
        Tor.restAfter = 60_000
    }

    @Test fun canBeUsedAfterSleeping() {
        val from = System.currentTimeMillis()
        Tor.pretend = false
        onMain { Tor.use(who) }
        // Without the Tor network there is nothing to test.
        assumeTrue(waits(150) { Tor.ready.value })
        assertTrue(listens(Tor.port))

        Tor.restAfter = 500
        repeat(3) {
            val before = Tor.port
            onMain { Tor.leave(who) }
            assertTrue("asleep", waits(20) { !Tor.ready.value && !listens(before) })
            onMain { Tor.use(who) }
            assertTrue("awake", waits(30) { Tor.ready.value })
            android.util.Log.i("Mimamori", "Tor port $before, now ${Tor.port}; the old one listens: ${listens(before)}")
            assertTrue("listening", listens(Tor.port))
        }
        // Back at once, before it has finished going to sleep.
        onMain { Tor.leave(who) }
        Thread.sleep(505)
        onMain { Tor.use(who) }
        assertTrue("awake", waits(30) { Tor.ready.value && listens(Tor.port) })
        Thread.sleep(1500)
        assertTrue("still awake", Tor.ready.value && listens(Tor.port))
        assertFalse("${Tor.steps.value}", Tor.steps.value.any { it.bad && it.at >= from })
    }
}
