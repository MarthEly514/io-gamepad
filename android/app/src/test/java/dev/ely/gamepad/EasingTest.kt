package dev.ely.gamepad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EasingTest {
    private val values = FloatArray(1)

    /** Runs frames until nothing moves; returns how many ms that took. */
    private fun settle(easing: Easing, target: Float, time: Float, frame: Long): Long {
        var now = 1_000_000L // long after any previous frame
        val start = now
        var previous = values[0]
        do {
            easing.nextFrame(now)
            easing.step(values, 0, target, time)
            assertTrue("steady, without overshoot", if (target > previous) values[0] in previous..target else values[0] in target..previous)
            previous = values[0]
            now += frame
        } while (easing.moving)
        return now - start
    }

    @Test
    fun arrivesExactlyAndStops() {
        for (frame in longArrayOf(8, 16)) { // 120 and 60 Hz take equally long
            assertTrue(settle(Easing { true }, 1f, 35f, frame) in 130..250)
            assertEquals(1f, values[0])
            assertTrue(settle(Easing { true }, 0f, 80f, frame) in 350..500)
            assertEquals(0f, values[0])
        }
    }

    @Test
    fun firstFrameAfterAPauseDoesNotJump() {
        val easing = Easing { true }
        easing.nextFrame(1_000_000)
        assertTrue(easing.step(values, 0, 1f, 35f) < 0.5f)
    }

    @Test
    fun jumpsWhenAnimationsAreOff() {
        val easing = Easing { false }
        easing.nextFrame(0)
        assertEquals(1f, easing.step(values, 0, 1f, 35f))
        assertFalse(easing.moving)
    }
}
