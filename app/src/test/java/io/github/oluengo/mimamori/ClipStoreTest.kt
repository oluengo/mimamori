package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.clips.Clip
import io.github.oluengo.mimamori.clips.ClipStore
import org.junit.Assert.assertEquals
import org.junit.Test

class ClipStoreTest {
    private val now = 1_800_000_000_000
    private val hour = 3600_000L
    private val mb = 1_000_000L
    private val plenty = 50_000 * mb

    /** Newest first, one every [hours]. */
    private fun clips(count: Int, hours: Int, size: Long) = List(count) { Clip("$it", now - it * hours * hour, 20_000, size, false) }

    private fun expired(clips: List<Clip>, free: Long) = ClipStore.expired(clips, now, free).map { it.id.toInt() }

    @Test fun nothingWhileThereIsRoom() = assertEquals(emptyList<Int>(), expired(clips(40, 4, 10 * mb), plenty))

    @Test fun noneIfItWouldNotBeEnough() {
        // 300 MB in 30 clips, of which 10 could go: 100 MB, and 200 are missing.
        assertEquals(emptyList<Int>(), expired(clips(30, 5, 10 * mb), 800 * mb))
    }

    @Test fun onlyTheOldestOnesNeeded() = assertEquals(listOf(39, 38, 37), expired(clips(40, 4, 10 * mb), 975 * mb))

    @Test fun theNewestTwentyStay() {
        assertEquals(emptyList<Int>(), expired(clips(20, 8, 100 * mb), 950 * mb))
        assertEquals(listOf(20), expired(clips(21, 8, 100 * mb), 950 * mb))
    }

    @Test fun thoseOfTheLastDayStay() {
        // One per hour: 0 to 24 are from the last day.
        assertEquals(emptyList<Int>(), expired(clips(25, 1, 100 * mb), 950 * mb))
        assertEquals(listOf(25), expired(clips(26, 1, 100 * mb), 950 * mb))
    }

    @Test fun sevenDaysAndTenGigabytesAsAlways() {
        assertEquals(listOf(8, 9), expired(clips(10, 24, 10 * mb), plenty))
        assertEquals(listOf(5, 4), expired(clips(6, 1, 2500 * mb), plenty))
        // What they free counts, before looking for more.
        assertEquals(listOf(8, 9), expired(clips(10, 24, 10 * mb), 985 * mb))
    }
}
