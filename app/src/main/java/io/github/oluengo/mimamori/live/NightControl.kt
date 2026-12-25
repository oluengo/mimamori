package io.github.oluengo.mimamori.live

enum class Night { AUTO, ON, OFF }

/** How long the sensor gathers light, and how much it amplifies it. */
data class Exposure(val timeNs: Long, val iso: Int) {
    val total get() = timeNs.toDouble() * iso
}

/** Also when the phone barely manages by stretching its own exposure, though the picture is not black. */
private fun isDark(brightness: Float, automatic: Exposure?) =
    brightness < NightControl.DARK || (brightness < NightControl.DIM && automatic != null && automatic.total >= NightControl.STRETCHED)

/**
 * Decides when it is too dark for the phone's automatic exposure, and then how to expose: first
 * more time (fewer pictures per second), then more gain.
 */
class NightControl(private val minTimeNs: Long, private val maxTimeNs: Long, private val minIso: Int, private val maxIso: Int) {
    /** Null while the phone's own exposure is in charge. */
    var exposure: Exposure? = null
        private set
    private var darkSince = 0L
    private var brightSince = 0L
    private var limit = 0.0
    private var lastMode = Night.AUTO

    /**
     * @param brightness average of the picture, from 0 to 255
     * @param automatic what the phone's own exposure last used
     */
    fun update(now: Long, mode: Night, brightness: Float, automatic: Exposure?): Exposure? {
        // From always to automatic: the phone's own exposure starts again, and decides if it is dark.
        if (mode == Night.AUTO && lastMode == Night.ON) {
            exposure = null
            darkSince = 0
        }
        lastMode = mode
        val current = exposure
        if (mode == Night.OFF) {
            exposure = null
            darkSince = 0
        } else if (current == null) {
            if (!isDark(brightness, automatic) && mode == Night.AUTO) {
                darkSince = 0
            } else {
                if (darkSince == 0L) darkSince = now
                if (automatic != null && (mode == Night.ON || now - darkSince >= PATIENCE)) {
                    limit = automatic.total
                    brightSince = 0
                    exposure = split(automatic.total * correction(brightness, mode))
                }
            }
        } else {
            val factor = correction(brightness, mode)
            // Small differences are left alone, so that a still picture stays still.
            val next = if (factor in 0.75..1.33) current else split(current.total * factor)
            if (mode == Night.AUTO && next.total < limit / 2) {
                if (brightSince == 0L) brightSince = now
                if (now - brightSince >= PATIENCE) {
                    exposure = null
                    darkSince = 0
                    return null
                }
            } else {
                brightSince = 0
            }
            exposure = next
        }
        return exposure
    }

    private fun correction(brightness: Float, mode: Night) = ((if (mode == Night.ON) BRIGHT else TARGET) / brightness.coerceAtLeast(1f)).toDouble().coerceIn(0.4, 2.5)

    private fun split(total: Double): Exposure {
        val time = (total / minIso).toLong().coerceIn(minTimeNs, maxTimeNs)
        return Exposure(time, (total / time).toInt().coerceIn(minIso, maxIso))
    }

    companion object {
        private const val TARGET = 95f

        /** Asked for by hand, it has to show. */
        private const val BRIGHT = 135f
        const val DARK = 48f
        const val DIM = 85f

        /** A thirtieth of a second at ISO 1000. */
        const val STRETCHED = 33_000_000.0 * 1000
        const val PATIENCE = 3000L
    }
}

/**
 * For phones that do not let the app choose the exposure, or do not obey: decides when to ask their
 * automatic one to slow down and gather more light.
 */
class NightAssist {
    var on = false
        private set
    private var since = 0L
    private var limit: Double? = null
    private var lastMode = Night.AUTO

    fun update(now: Long, mode: Night, brightness: Float, automatic: Exposure?): Boolean {
        if (mode == Night.AUTO && lastMode == Night.ON) on = false
        if (mode != lastMode) since = 0
        lastMode = mode
        if (mode != Night.AUTO) {
            on = mode == Night.ON
            return on
        }
        val change = when {
            !on -> isDark(brightness, automatic)
            limit != null && automatic != null -> automatic.total < limit!! / 2
            else -> brightness > 170
        }
        if (!change) {
            since = 0
        } else if (since == 0L) {
            since = now
        } else if (now - since >= NightControl.PATIENCE) {
            on = !on
            since = 0
            limit = automatic?.total
        }
        return on
    }
}
