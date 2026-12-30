package dev.ely.gamepad

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

enum class Layout { XBOX, PLAYSTATION }

/** Button bits, named by position so both layouts share them (A is also Cross, and so on). */
object Btn {
    const val A = 1 shl 0
    const val B = 1 shl 1
    const val X = 1 shl 2
    const val Y = 1 shl 3
    const val LB = 1 shl 4
    const val RB = 1 shl 5
    const val BACK = 1 shl 6
    const val START = 1 shl 7
    const val GUIDE = 1 shl 8
    const val L3 = 1 shl 9
    const val R3 = 1 shl 10
    const val UP = 1 shl 11
    const val DOWN = 1 shl 12
    const val LEFT = 1 shl 13
    const val RIGHT = 1 shl 14
    const val TOUCHPAD = 1 shl 15
}

/** Everything the controller is doing right now. Sticks are -1..1 with Y down, triggers 0..1. */
data class PadState(
    val layout: Layout = Layout.XBOX,
    val buttons: Int = 0,
    val lx: Float = 0f, val ly: Float = 0f,
    val rx: Float = 0f, val ry: Float = 0f,
    val lt: Float = 0f, val rt: Float = 0f,
    /** Total touchpad travel, see [Touchpad]. */
    val touchX: Int = 0, val touchY: Int = 0,
) {
    /** Packet for pc/gamepad_receiver.py. */
    fun packet(seq: Int): ByteArray {
        fun axis(v: Float) = (v * 32767).roundToInt().toShort()
        return ByteBuffer.allocate(PACKET_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .put(STATE_MAGIC).put(layout.ordinal.toByte()).putShort(seq.toShort())
            .putShort(buttons.toShort())
            .putShort(axis(lx)).putShort(axis(ly)).putShort(axis(rx)).putShort(axis(ry))
            .put(trigger(lt)).put(trigger(rt))
            .putShort(touchX.toShort()).putShort(touchY.toShort())
            .array()
    }

    /** Bluetooth report [HID_MOUSE]: the touchpad's click, and its travel since [last]. */
    fun mouseReport(last: PadState): ByteArray =
        ByteBuffer.allocate(HID_MOUSE_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .put(if (buttons and Btn.TOUCHPAD != 0) 1 else 0)
            .putShort((touchX - last.touchX).toShort()).putShort((touchY - last.touchY).toShort())
            .array()

    /**
     * The step to send first when a trigger jumps past its middle, or null. Browsers ignore an axis until
     * they have seen it near the middle, which a real trigger always passes.
     */
    fun halfway(last: PadState): PadState? {
        fun jumps(from: Float, to: Float) = from < 0.45f && to > 0.55f
        val left = jumps(last.lt, lt)
        val right = jumps(last.rt, rt)
        return if (left || right) copy(lt = if (left) 0.5f else lt, rt = if (right) 0.5f else rt) else null
    }

    /** Bluetooth report [HID_GAMEPAD]. */
    fun hidReport(): ByteArray {
        fun axis(v: Float) = ((v + 1) / 2 * 65535).roundToInt().toShort()
        var bits = 0
        HID_BUTTONS.forEachIndexed { i, button -> if (buttons and button != 0) bits = bits or (1 shl i) }
        return ByteBuffer.allocate(HID_REPORT_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(bits.toShort()).put(hat().toByte())
            .putShort(axis(lx)).putShort(axis(ly)).putShort(axis(rx)).putShort(axis(ry))
            .put(trigger(lt)).put(trigger(rt))
            .array()
    }

    private fun trigger(v: Float) = (v * 255).roundToInt().toByte()

    /** 1 is up, counting clockwise in eighths; 0 is released. */
    private fun hat(): Int {
        fun on(bit: Int) = if (buttons and bit != 0) 1 else 0
        val x = on(Btn.RIGHT) - on(Btn.LEFT)
        val y = on(Btn.DOWN) - on(Btn.UP)
        return arrayOf(intArrayOf(8, 1, 2), intArrayOf(7, 0, 3), intArrayOf(6, 5, 4))[y + 1][x + 1]
    }

    companion object {
        const val PACKET_SIZE = 22
        const val HID_REPORT_SIZE = 13
        const val HID_MOUSE_SIZE = 5

        /** Report numbers in [HID_DESCRIPTOR]. */
        const val HID_GAMEPAD = 1
        const val HID_MOUSE = 2

        val STATE_MAGIC = "GPS".toByteArray()
        val ACK_MAGIC = "GPA".toByteArray()
        val BYE = "GPX".toByteArray()
        val DISCOVER = "GP?".toByteArray()
        val OFFER = "GP!".toByteArray()

        /**
         * The buttons and axes are those of an Xbox pad on Linux, in the same order, because browsers and
         * many games only count them. The touchpad's click comes after.
         */
        private val HID_BUTTONS = intArrayOf(
            Btn.A, Btn.B, Btn.X, Btn.Y, Btn.LB, Btn.RB, Btn.BACK, Btn.START, Btn.GUIDE, Btn.L3, Btn.R3, Btn.TOUCHPAD,
        )

        val HID_DESCRIPTOR: ByteArray = intArrayOf(
            0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, 0x85, 0x01, // Generic Desktop, Gamepad, Application, report 1
            0x05, 0x09, 0x09, 0x01, 0x09, 0x02, 0x09, 0x04, 0x09, 0x05, 0x09, 0x07, 0x09, 0x08, // Buttons, see HID_BUTTONS
            0x09, 0x0B, 0x09, 0x0C, 0x09, 0x0D, 0x09, 0x0E, 0x09, 0x0F, 0x09, 0x10,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x0C, 0x81, 0x02,
            0x95, 0x04, 0x81, 0x03, // Padding to whole bytes
            0x05, 0x01, 0x09, 0x39, // Hat switch, 1-8 with a null state
            0x15, 0x01, 0x25, 0x08, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
            0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
            0x45, 0x00, 0x65, 0x00, 0x81, 0x03, // Padding to a whole byte
            0x09, 0x30, 0x09, 0x31, 0x09, 0x33, 0x09, 0x34, // X, Y, Rx, Ry: the two sticks
            0x15, 0x00, 0x27, 0xFF, 0xFF, 0x00, 0x00, 0x75, 0x10, 0x95, 0x04, 0x81, 0x02,
            0x09, 0x32, 0x09, 0x35, // Z and Rz: the two triggers
            0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02,
            0xC0,
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, 0x02, // Mouse, for the touchpad, report 2
            0x09, 0x01, 0xA1, 0x00, // Pointer, Physical
            0x05, 0x09, 0x19, 0x01, 0x29, 0x01, // One button
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x01, 0x81, 0x02,
            0x75, 0x07, 0x81, 0x03, // Padding to a whole byte
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, // X and Y, relative
            0x16, 0x01, 0x80, 0x26, 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x02, 0x81, 0x06,
            0xC0, 0xC0,
        ).map { it.toByte() }.toByteArray()
    }
}
