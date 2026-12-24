package io.github.oluengo.mimamori.live

enum class Night { AUTO, ON, OFF }

/** How long the sensor gathers light, and how much it amplifies it. */
data class Exposure(val timeNs: Long, val iso: Int) {
    val total get() = timeNs.toDouble() * iso
}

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

    /**
     * @param brightness average of the picture, from 0 to 255
     * @param automatic what the phone's own exposure last used
     */
    fun update(now: Long, mode: Night, brightness: Float, automatic: Exposure?): Exposure? {
        val current = exposure
        if (mode == Night.OFF) {
            exposure = null
            darkSince = 0
        } else if (current == null) {
            if (brightness >= DARK && mode == Night.AUTO) {
                darkSince = 0
            } else {
                if (darkSince == 0L) darkSince = now
                if (automatic != null && (mode == Night.ON || now - darkSince >= PATIENCE)) {
                    limit = automatic.total
                    brightSince = 0
                    exposure = split(automatic.total * correction(brightness))
                }
            }
        } else {
            val factor = correction(brightness)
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

    private fun correction(brightness: Float) = (TARGET / brightness.coerceAtLeast(1f)).toDouble().coerceIn(0.4, 2.5)

    private fun split(total: Double): Exposure {
        val time = (total / minIso).toLong().coerceIn(minTimeNs, maxTimeNs)
        return Exposure(time, (total / time).toInt().coerceIn(minIso, maxIso))
    }

    companion object {
        private const val TARGET = 95f
        private const val DARK = 48f
        private const val PATIENCE = 3000L
    }
}
