package dev.ely.gamepad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadTest {
    private val pad = Touchpad(countsPerPixel = 2f, slop = 10f)

    @Test
    fun tapClicksWithoutMoving() {
        pad.down(100f, 100f)
        pad.move(104f, 100f)
        assertFalse(pad.pressed)
        assertTrue(pad.up())
        assertTrue(pad.pressed)
        pad.release()
        assertFalse(pad.pressed)
        assertEquals(0, pad.x)
    }

    @Test
    fun slidingMovesWithoutClicking() {
        pad.down(100f, 100f)
        pad.move(120f, 100f)
        pad.move(130f, 95f)
        pad.hold()
        assertFalse(pad.up())
        assertFalse(pad.pressed)
        assertEquals(20 to -10, pad.x to pad.y)
        pad.down(0f, 0f) // elsewhere: no jump
        assertEquals(20 to -10, pad.x to pad.y)
    }

    @Test
    fun holdingFirstDrags() {
        pad.down(0f, 0f)
        pad.hold()
        pad.move(20f, 0f)
        pad.move(25f, 0f)
        assertTrue(pad.pressed)
        assertEquals(10, pad.x)
        assertFalse(pad.up())
        assertFalse(pad.pressed)
    }
}
