package io.github.oluengo.mimamori.clips

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Part of the picture, from 0 to 1. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Finds movement by comparing the brightness of a [GRID] x [GRID] mosaic with a background that
 * adapts slowly. Changes of the whole picture (clouds, a lamp) do not count.
 */
class MotionDetector {
    private var background: FloatArray? = null
    private var hits = 0

    fun reset() {
        background = null
        hits = 0
    }

    /**
     * @param luma brightness of a square picture of [SIZE] x [SIZE], as it comes from the camera
     * @param rotation degrees to turn it clockwise to see it upright
     * @param sensitivity from 1 to 10
     * @param ignored one bit for each square of an 8 x 8 grid, by rows, on the upright picture
     * @return where the movement is on the upright picture, or null
     */
    fun analyze(luma: ByteArray, rotation: Int, sensitivity: Int, ignored: Long): Box? {
        val cells = mosaic(luma, rotation)
        val past = background
        if (past == null) {
            background = cells
            return null
        }
        val differences = FloatArray(cells.size) { cells[it] - past[it] }
        val shift = differences.sortedArray()[cells.size / 2]
        val level = (sensitivity.coerceIn(1, 10) - 1) / 9f
        // In the dark the picture is full of grain: what most of it does is not movement.
        val grain = FloatArray(cells.size) { abs(differences[it] - shift) }.sortedArray()[cells.size / 2] * 1.48f
        val threshold = maxOf(36f - 28f * level, 5f * grain)
        val needed = (40f * (3f / 40f).pow(level)).roundToInt()

        var changed = 0
        var counted = 0
        var left = GRID
        var top = GRID
        var right = -1
        var bottom = -1
        for (y in 0 until GRID) for (x in 0 until GRID) {
            if (abs(differences[y * GRID + x] - shift) <= threshold) continue
            changed++
            if ((ignored ushr (y / ZONE * 8 + x / ZONE)) and 1L == 1L) continue
            counted++
            left = minOf(left, x); right = maxOf(right, x)
            top = minOf(top, y); bottom = maxOf(bottom, y)
        }
        if (changed > cells.size * 7 / 10) {
            // Everything changed: the light, or somebody moved the phone. Learn the new view.
            reset()
            background = cells
            return null
        }
        for (i in cells.indices) past[i] += differences[i] * LEARNING
        hits = if (counted >= needed) hits + 1 else 0
        // Twice in a row, so a single noisy picture is not enough.
        if (hits < 2) return null
        val unit = 1f / GRID
        return Box(left * unit, top * unit, (right + 1) * unit, (bottom + 1) * unit)
    }

    private fun mosaic(luma: ByteArray, rotation: Int): FloatArray {
        val cells = FloatArray(GRID * GRID)
        val step = SIZE / GRID
        val last = GRID - 1
        for (cy in 0 until GRID) for (cx in 0 until GRID) {
            var sum = 0
            for (y in cy * step until (cy + 1) * step) for (x in cx * step until (cx + 1) * step) {
                sum += luma[y * SIZE + x].toInt() and 0xff
            }
            val index = when (rotation) {
                90 -> cx * GRID + (last - cy)
                180 -> (last - cy) * GRID + (last - cx)
                270 -> (last - cx) * GRID + cy
                else -> cy * GRID + cx
            }
            cells[index] = sum / (step * step).toFloat()
        }
        return cells
    }

    companion object {
        const val SIZE = 128
        const val GRID = 32
        private const val ZONE = GRID / 8
        private const val LEARNING = 0.08f
    }
}
