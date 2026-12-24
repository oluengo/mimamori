package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.live.Exposure
import io.github.oluengo.mimamori.live.Night
import io.github.oluengo.mimamori.live.NightControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightControlTest {
    /** A room: brightness follows light and exposure, and the phone's own exposure has a limit. */
    private class Room(var light: Double) {
        val control = NightControl(100_000, 200_000_000, 100, 6400)
        private val limit = Exposure(66_000_000, 1600)
        var now = 0L

        private fun brightness(exposure: Exposure) = (light * exposure.total / 1e9).coerceAtMost(255.0).toFloat()

        private fun automatic(): Exposure {
            val wanted = 110.0 / light * 1e9
            if (wanted >= limit.total) return limit
            val time = (wanted / 100).toLong().coerceIn(1, limit.timeNs)
            return Exposure(time, (wanted / time).toInt())
        }

        fun wait(seconds: Int, mode: Night = Night.AUTO): Float {
            var seen = 0f
            repeat(seconds) {
                now += 1000
                seen = brightness(control.exposure ?: automatic())
                control.update(now, mode, seen, automatic())
            }
            return seen
        }
    }

    @Test fun aLitRoomIsLeftToThePhone() {
        val room = Room(light = 5.0)
        room.wait(60)
        assertNull(room.control.exposure)
    }

    @Test fun aDarkRoomGetsLongerExposuresAndBecomesVisible() {
        val room = Room(light = 0.2)
        assertTrue(room.wait(1) < 48)
        assertNull("not at once", room.control.exposure)
        val seen = room.wait(30)
        assertNotNull(room.control.exposure)
        assertTrue("brightness $seen", seen in 70f..130f)
        assertEquals(200_000_000, room.control.exposure!!.timeNs)
    }

    @Test fun itSettles() {
        val room = Room(light = 0.2)
        room.wait(30)
        val exposure = room.control.exposure
        room.wait(60)
        assertEquals(exposure, room.control.exposure)
    }

    @Test fun completeDarknessStaysWithinTheLimits() {
        val room = Room(light = 0.0001)
        room.wait(60)
        assertEquals(Exposure(200_000_000, 6400), room.control.exposure)
    }

    @Test fun turningOnALampReturnsToNormalAndStaysThere() {
        val room = Room(light = 0.2)
        room.wait(30)
        room.light = 20.0
        room.wait(20)
        assertNull(room.control.exposure)
        room.wait(60)
        assertNull(room.control.exposure)
    }

    @Test fun alwaysAndNever() {
        val lit = Room(light = 5.0)
        lit.wait(5, Night.ON)
        assertNotNull(lit.control.exposure)
        lit.wait(60, Night.ON)
        assertNotNull(lit.control.exposure)
        lit.wait(1, Night.OFF)
        assertNull(lit.control.exposure)

        val dark = Room(light = 0.05)
        dark.wait(60, Night.OFF)
        assertNull(dark.control.exposure)
    }
}
