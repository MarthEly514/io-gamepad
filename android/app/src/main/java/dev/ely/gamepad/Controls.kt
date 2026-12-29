package dev.ely.gamepad

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

enum class Glyph { A, B, X, Y, CROSS, CIRCLE, SQUARE, TRIANGLE, L3, R3, VIEW, MENU, SHARE, OPTIONS, HOME }

/** One thing on the controller that a finger can hold. */
sealed class Control(val bounds: RectF) {
    val x get() = bounds.centerX()
    val y get() = bounds.centerY()
    val r get() = bounds.width() / 2

    /** What is on screen: how far pressed, then a stick's position, or each arm of a D-pad. */
    val shown = FloatArray(4)

    val isTouchpad get() = this is Plate && bit == Btn.TOUCHPAD

    /** How far a finger is from the control, 1 being its edge. */
    open fun reach(px: Float, py: Float) = hypot(px - x, py - y) / r
}

private fun circle(x: Float, y: Float, r: Float) = RectF(x - r, y - r, x + r, y + r)

private fun plateReach(b: RectF, px: Float, py: Float) =
    maxOf(abs(px - b.centerX()) / (b.width() / 2), abs(py - b.centerY()) / (b.height() / 2))

class Button(val bit: Int, val glyph: Glyph, x: Float, y: Float, r: Float) : Control(circle(x, y, r)) {
    val isFace get() = bit and (Btn.A or Btn.B or Btn.X or Btn.Y) != 0
}

/** Bumpers and the touchpad. */
class Plate(val bit: Int, val label: String, rect: RectF) : Control(rect) {
    override fun reach(px: Float, py: Float) = plateReach(bounds, px, py)
}

class Trigger(val left: Boolean, val label: String, rect: RectF) : Control(rect) {
    override fun reach(px: Float, py: Float) = plateReach(bounds, px, py)

    /** Analog triggers are pulled by sliding down. */
    fun pull(py: Float, analog: Boolean) =
        if (analog) ((py - bounds.top) / (bounds.height() * 0.85f)).coerceIn(0.05f, 1f) else 1f
}

class Stick(val left: Boolean, x: Float, y: Float, r: Float) : Control(circle(x, y, r)) {
    val travel = r * 0.62f

    fun deflection(px: Float, py: Float): Pair<Float, Float> {
        val dx = (px - x) / travel
        val dy = (py - y) / travel
        val length = hypot(dx, dy)
        if (length < DEAD_ZONE) return 0f to 0f
        val scale = min(1f, (length - DEAD_ZONE) / (1 - DEAD_ZONE)) / length
        return dx * scale to dy * scale
    }

    private companion object {
        const val DEAD_ZONE = 0.08f
    }
}

class DPad(x: Float, y: Float, r: Float) : Control(circle(x, y, r)) {
    /** Eight directions, so diagonals press two arms. */
    fun buttons(px: Float, py: Float): Int {
        if (reach(px, py) < 0.2f) return 0
        val eighth = (atan2(py - y, px - x) / (Math.PI / 4)).roundToInt() and 7
        return DIRECTIONS[eighth]
    }

    private companion object {
        val DIRECTIONS = intArrayOf(
            Btn.RIGHT, Btn.RIGHT or Btn.DOWN, Btn.DOWN, Btn.DOWN or Btn.LEFT,
            Btn.LEFT, Btn.LEFT or Btn.UP, Btn.UP, Btn.UP or Btn.RIGHT,
        )
    }
}

/** The status strip at the top, which opens the menu. */
class MenuPlate(rect: RectF) : Control(rect) {
    override fun reach(px: Float, py: Float) = plateReach(bounds, px, py)
}

/**
 * Places the controls inside [area]. All sizes are hundredths of its height ([u]); the halves hang
 * off the left and right edges so that thumbs reach them on any screen width.
 */
fun arrange(layout: Layout, area: RectF, u: Float): List<Control> {
    val xbox = layout == Layout.XBOX
    val middle = area.centerX()
    fun x(v: Float) = if (v >= 0) area.left + v * u else area.right + v * u
    fun y(v: Float) = area.top + v * u
    fun rect(l: Float, t: Float, r: Float, b: Float) = RectF(l, y(t), r, y(b))

    val faceX = -25f
    fun face(bit: Int, dx: Int, dy: Int, xboxGlyph: Glyph, psGlyph: Glyph) =
        Button(bit, if (xbox) xboxGlyph else psGlyph, x(faceX) + dx * 12.5f * u, y(50f + dy * 12.5f), 8f * u)

    val outerLeft = x(24f) to y(50f)
    val innerLeft = x(if (xbox) 57f else 60f) to y(76f)
    val innerRight = x(if (xbox) -57f else -60f) to y(76f)
    val (stick, dpad) = if (xbox) outerLeft to innerLeft else innerLeft to outerLeft

    return listOf(
        Trigger(true, if (xbox) "LT" else "L2", rect(x(3f), 3f, x(44f), 16f)),
        Trigger(false, if (xbox) "RT" else "R2", rect(x(-44f), 3f, x(-3f), 16f)),
        Plate(Btn.LB, if (xbox) "LB" else "L1", rect(x(3f), 18.5f, x(44f), 28f)),
        Plate(Btn.RB, if (xbox) "RB" else "R1", rect(x(-44f), 18.5f, x(-3f), 28f)),
        Stick(true, stick.first, stick.second, (if (xbox) 17f else 15.5f) * u),
        Stick(false, innerRight.first, innerRight.second, 15.5f * u),
        DPad(dpad.first, dpad.second, 20.5f * u), // as wide as the face buttons together
        face(Btn.A, 0, 1, Glyph.A, Glyph.CROSS),
        face(Btn.B, 1, 0, Glyph.B, Glyph.CIRCLE),
        face(Btn.X, -1, 0, Glyph.X, Glyph.SQUARE),
        face(Btn.Y, 0, -1, Glyph.Y, Glyph.TRIANGLE),
        Button(Btn.L3, Glyph.L3, x(13f), y(86f), 6f * u),
        Button(Btn.R3, Glyph.R3, x(-13f), y(86f), 6f * u),
        MenuPlate(rect(middle - 27 * u, 3f, middle + 27 * u, 13f)),
    ) + if (xbox) listOf(
        Button(Btn.BACK, Glyph.VIEW, middle - 16 * u, y(38f), 5.5f * u),
        Button(Btn.GUIDE, Glyph.HOME, middle, y(38f), 7f * u),
        Button(Btn.START, Glyph.MENU, middle + 16 * u, y(38f), 5.5f * u),
    ) else listOf(
        Plate(Btn.TOUCHPAD, "TOUCHPAD", rect(middle - 21 * u, 18.5f, middle + 21 * u, 42f)),
        Button(Btn.BACK, Glyph.SHARE, middle - 16 * u, y(51f), 5.5f * u),
        Button(Btn.GUIDE, Glyph.HOME, middle, y(53f), 6.5f * u),
        Button(Btn.START, Glyph.OPTIONS, middle + 16 * u, y(51f), 5.5f * u),
    )
}
