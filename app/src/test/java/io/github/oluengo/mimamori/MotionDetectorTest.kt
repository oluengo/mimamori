package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.clips.Box
import io.github.oluengo.mimamori.clips.MotionDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

class MotionDetectorTest {
    private val size = MotionDetector.SIZE
    private val random = Random(1)

    /** A gradient with camera noise, and a square at [x], [y] if given. */
    private fun picture(x: Int = -1, y: Int = -1, side: Int = 24, light: Int = 0, grain: Int = 6) = ByteArray(size * size) {
        val px = it % size
        val py = it / size
        val inside = x >= 0 && px in x until x + side && py in y until y + side
        val value = (if (inside) 220 else 60 + px / 2) + light + (random.nextGaussian() * grain).toInt()
        value.coerceIn(0, 255).toByte()
    }

    private fun MotionDetector.see(picture: ByteArray, rotation: Int = 0, sensitivity: Int = 6, ignored: Long = 0): Box? =
        analyze(picture, rotation, sensitivity, ignored)

    private fun settled() = MotionDetector().apply { repeat(10) { see(picture()) } }

    @Test fun noiseIsNotMovement() {
        for (sensitivity in listOf(1, 6, 10)) {
            val detector = MotionDetector()
            repeat(300) { assertNull("sensitivity $sensitivity", detector.see(picture(), sensitivity = sensitivity)) }
        }
    }

    @Test fun grainInTheDarkIsNotMovementButSomebodyIs() {
        val detector = MotionDetector()
        repeat(300) { assertNull(detector.see(picture(grain = 40))) }
        detector.see(picture(32, 48, side = 40, grain = 40))
        assertNotNull(detector.see(picture(32, 48, side = 40, grain = 40)))
    }

    @Test fun findsWhereSomethingMoves() {
        val detector = settled()
        assertNull("one picture is not enough", detector.see(picture(32, 64)))
        assertEquals(Box(.25f, .5f, .4375f, .6875f), detector.see(picture(32, 64)))
    }

    @Test fun lightChangesAreNotMovement() {
        val detector = settled()
        repeat(20) { assertNull(detector.see(picture(light = 60))) }
    }

    @Test fun whatStaysStillBecomesBackground() {
        val detector = settled()
        repeat(60) { detector.see(picture(32, 64)) }
        assertNull(detector.see(picture(32, 64)))
    }

    @Test fun ignoredSquaresDoNotCount() {
        // The square covers columns 2 and 3 of rows 4 and 5 of the 8 x 8 grid.
        var ignored = 0L
        for (y in 4..5) for (x in 2..3) ignored = ignored or (1L shl (y * 8 + x))
        val detector = settled()
        repeat(5) { assertNull(detector.see(picture(32, 64), ignored = ignored)) }
        val other = settled()
        other.see(picture(80, 16), ignored = ignored)
        assertNotNull(other.see(picture(80, 16), ignored = ignored))
    }

    @Test fun followsTheRotationOfTheCamera() {
        // Top left as the sensor sees it.
        val expected = mapOf(
            0 to Box(0f, 0f, .1875f, .1875f),
            90 to Box(.8125f, 0f, 1f, .1875f),
            180 to Box(.8125f, .8125f, 1f, 1f),
            270 to Box(0f, .8125f, .1875f, 1f),
        )
        for ((rotation, box) in expected) {
            val detector = MotionDetector()
            repeat(10) { detector.see(picture(), rotation) }
            detector.see(picture(0, 0), rotation)
            assertEquals("rotation $rotation", box, detector.see(picture(0, 0), rotation))
        }
    }
}
