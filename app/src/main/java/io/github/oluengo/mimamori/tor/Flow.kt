package io.github.oluengo.mimamori.tor

/**
 * How much video fits. Nothing gets lost in Tor, but what does not fit piles up on the way and
 * arrives later and later; so it looks at how long each picture takes to be acknowledged, leaves
 * out pictures before compressing them, and lowers the quality. Times in milliseconds.
 */
class Flow(private val most: Int = 1_500_000) {
    private class Sent(val number: Int, val at: Long)

    private val flying = ArrayDeque<Sent>()

    /** The shortest trip there and back; it forgets it little by little, as routes change. */
    private var best = 1500.0
    private var loweredAt = 0L
    private var calmSince = 0L

    /** Bits per second. */
    var rate = minOf(900_000, most)
        private set

    @Synchronized fun sent(number: Int, at: Long) {
        flying += Sent(number, at)
    }

    @Synchronized fun arrived(number: Int, at: Long) {
        var trip: Long? = null
        while (flying.isNotEmpty() && flying.first().number <= number) trip = at - flying.removeFirst().at
        if (trip == null) return
        best = minOf(trip.toDouble(), best + .2)
        when {
            trip > best * 1.4 + 150 -> calmSince = at
            at - calmSince > 3000 -> {
                rate = minOf(most, (rate * 1.15).toInt())
                calmSince = at
            }
        }
    }

    /** Whether another picture can leave now. */
    @Synchronized fun fits(at: Long): Boolean {
        val oldest = flying.firstOrNull() ?: return true
        if (at - oldest.at <= best * 1.6 + 300) return true
        if (at - loweredAt > 1000) {
            rate = maxOf(LEAST, (rate * .75).toInt())
            loweredAt = at
        }
        calmSince = at
        return false
    }

    companion object {
        const val LEAST = 120_000
    }
}
