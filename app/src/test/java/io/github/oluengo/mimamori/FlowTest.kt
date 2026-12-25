package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.tor.Flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTest {
    /**
     * A minute of video at 15 pictures a second over a way that carries [capacity] bits per second
     * and takes [delay] ms there and back. Returns how many pictures left and the longest wait at the end.
     */
    private fun minute(flow: Flow, capacity: Int, delay: Long): Pair<Int, Long> {
        val onTheWay = ArrayDeque<Pair<Int, Long>>()
        var number = 0
        var freeAt = 0L
        var longest = 0L
        for (now in 0L until 60_000L step 66) {
            while (onTheWay.isNotEmpty() && onTheWay.first().second <= now) onTheWay.removeFirst().let { flow.arrived(it.first, it.second) }
            if (!flow.fits(now)) continue
            flow.sent(++number, now)
            val bits = flow.rate / 15
            freeAt = maxOf(freeAt, now) + bits * 1000L / capacity
            onTheWay += number to freeAt + delay
            if (now > 40_000) longest = maxOf(longest, freeAt + delay - now)
        }
        return number to longest
    }

    @Test fun usesAllItsQualityWhenThereIsRoom() {
        val flow = Flow()
        val (pictures, wait) = minute(flow, 4_000_000, 400)
        assertEquals(1_500_000, flow.rate)
        assertTrue("$pictures", pictures > 890)
        assertTrue("$wait", wait < 600)
    }

    @Test fun lowersItInsteadOfFallingBehind() {
        val flow = Flow()
        val (pictures, wait) = minute(flow, 400_000, 600)
        assertTrue("${flow.rate}", flow.rate in 200_000..700_000)
        assertTrue("$pictures", pictures > 500)
        assertTrue("$wait", wait < 2500)
    }

    @Test fun waitsWhenNothingArrives() {
        val flow = Flow()
        var left = 0
        for (now in 0L until 20_000L step 66) if (flow.fits(now)) flow.sent(++left, now)
        assertTrue("$left", left < 45)
        flow.arrived(left, 20_000)
        assertTrue(flow.fits(20_066))
        assertTrue(flow.rate >= Flow.LEAST)
    }
}
