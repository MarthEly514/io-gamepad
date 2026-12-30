package dev.ely.gamepad

import org.junit.Assert.assertEquals
import org.junit.Test

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

class PadStateTest {
    private val busy = PadState(
        Layout.PLAYSTATION, Btn.A or Btn.Y or Btn.UP or Btn.RIGHT or Btn.TOUCHPAD,
        lx = -1f, ly = 1f, rx = 0f, ry = 0.5f, lt = 0f, rt = 1f, touchX = 70000, touchY = -2,
    )

    /** pc/test_receiver.py decodes the same layout; both sides must change together. */
    @Test
    fun packet() {
        assertEquals("475053" + "01" + "3412" + "09c8" + "0180" + "ff7f" + "0000" + "0040" + "00" + "ff" + "7011" + "feff", busy.packet(0x1234).hex())
        assertEquals(PadState.PACKET_SIZE, busy.packet(0).size)
    }

    @Test
    fun hidReport() {
        // The 1st, 4th and 12th button; hat up-right; sticks unsigned around 0x8000.
        assertEquals("0908" + "02" + "0000" + "ffff" + "0080" + "ffbf" + "00" + "ff", busy.hidReport().hex())
        assertEquals("0000" + "00" + "00800080" + "00800080" + "0000", PadState().hidReport().hex())
    }

    @Test
    fun triggersStopHalfway() {
        val pulled = PadState(rt = 1f)
        assertEquals("0080", pulled.halfway(PadState())!!.hidReport().hex().takeLast(4))
        assertEquals(null, pulled.halfway(pulled))
        assertEquals(null, PadState().halfway(pulled))
    }

    @Test
    fun mouseReportIsRelative() {
        assertEquals("01" + "0500" + "fdff", busy.mouseReport(busy.copy(touchX = 69995, touchY = 1)).hex())
        assertEquals("0000000000", PadState().mouseReport(PadState()).hex())
    }

    @Test
    fun hatCoversAllDirections() {
        val clockwise = listOf(
            Btn.UP, Btn.UP or Btn.RIGHT, Btn.RIGHT, Btn.RIGHT or Btn.DOWN,
            Btn.DOWN, Btn.DOWN or Btn.LEFT, Btn.LEFT, Btn.LEFT or Btn.UP,
        )
        assertEquals((1..8).toList(), clockwise.map { PadState(buttons = it).hidReport()[2].toInt() })
    }
}
