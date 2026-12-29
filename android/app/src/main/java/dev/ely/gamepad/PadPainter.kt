package dev.ely.gamepad

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Draws the controller in one skin. [u] is a hundredth of the controller's height. */
abstract class PadPainter(protected val theme: Theme, protected val u: Float) {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val path = Path()
    protected val box = RectF()

    // [pressed], [held] and [connected] go from 0 to 1, with everything in between while animating.
    abstract fun backdrop(c: Canvas, w: Float, h: Float, area: RectF, state: PadState)
    abstract fun button(c: Canvas, b: Button, pressed: Float)
    abstract fun plate(c: Canvas, p: Plate, pressed: Float)
    abstract fun trigger(c: Canvas, t: Trigger, value: Float)
    abstract fun stick(c: Canvas, s: Stick, dx: Float, dy: Float, held: Float)
    abstract fun dpad(c: Canvas, d: DPad, arms: FloatArray)
    abstract fun menu(c: Canvas, m: MenuPlate, text: String, connected: Float)

    protected fun fill(color: Int) = paint.apply {
        style = Paint.Style.FILL
        this.color = color
    }

    protected fun stroke(color: Int, width: Float) = paint.apply {
        style = Paint.Style.STROKE
        strokeWidth = width * u
        this.color = color
    }

    protected fun text(
        c: Canvas, text: String, x: Float, y: Float, size: Float, color: Int,
        align: Paint.Align = Paint.Align.CENTER, face: Typeface = theme.strong,
    ) {
        fill(color)
        paint.typeface = face
        paint.textSize = size * u
        paint.textAlign = align
        c.drawText(text, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }

    protected fun polygon(vararg points: Float) = path.apply {
        rewind()
        moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
        close()
    }

    /** A held stick swells, so that it still shows around a thumb. */
    protected fun grown(held: Float) = 1 + 0.5f * held

    /** From [rest] to the accent color. */
    protected fun lit(rest: Int, amount: Float) = Theme.blend(rest, theme.accent, amount)

    /** From [rest] to what reads best on the accent color. */
    protected fun litInk(rest: Int, amount: Float) = Theme.blend(rest, theme.on(theme.accent), amount)

    /** The three bars of a menu icon, [s] being half its width. */
    protected fun bars(c: Canvas, x: Float, y: Float, s: Float) {
        for (i in -1..1) c.drawLine(x - s, y + i * s * 0.7f, x + s, y + i * s * 0.7f, paint)
    }

    protected fun glyph(c: Canvas, glyph: Glyph, x: Float, y: Float, r: Float, color: Int) {
        val s = r * 0.42f
        stroke(color, 0.9f)
        when (glyph) {
            Glyph.A, Glyph.B, Glyph.X, Glyph.Y -> text(c, glyph.name, x, y, r / u * 1.05f, color)
            Glyph.L3, Glyph.R3 -> text(c, glyph.name, x, y, r / u * 0.75f, color)
            Glyph.CROSS -> {
                c.drawLine(x - s, y - s, x + s, y + s, paint)
                c.drawLine(x - s, y + s, x + s, y - s, paint)
            }
            Glyph.CIRCLE -> c.drawCircle(x, y, s * 1.1f, paint)
            Glyph.SQUARE -> c.drawRect(x - s, y - s, x + s, y + s, paint)
            Glyph.TRIANGLE ->
                c.drawPath(polygon(x, y - s * 1.25f, x + s * 1.15f, y + s * 0.75f, x - s * 1.15f, y + s * 0.75f), paint)
            Glyph.VIEW -> {
                stroke(color, 0.6f)
                c.drawRect(x - s, y - s, x + s * 0.35f, y + s * 0.35f, paint)
                c.drawPath(path.apply {
                    rewind()
                    moveTo(x + s * 0.35f, y - s * 0.35f)
                    lineTo(x + s, y - s * 0.35f)
                    lineTo(x + s, y + s)
                    lineTo(x - s * 0.35f, y + s)
                    lineTo(x - s * 0.35f, y + s * 0.35f)
                }, paint)
            }
            Glyph.MENU, Glyph.OPTIONS -> {
                stroke(color, 0.6f)
                bars(c, x, y, s)
            }
            Glyph.SHARE -> {
                stroke(color, 0.6f)
                c.drawLine(x, y - s, x, y + s * 0.3f, paint)
                c.drawLine(x - s * 0.5f, y - s * 0.5f, x, y - s, paint)
                c.drawLine(x + s * 0.5f, y - s * 0.5f, x, y - s, paint)
                c.drawPath(path.apply {
                    rewind()
                    moveTo(x - s, y)
                    lineTo(x - s, y + s)
                    lineTo(x + s, y + s)
                    lineTo(x + s, y)
                }, paint)
            }
            Glyph.HOME -> {
                stroke(color, 0.7f)
                c.drawPath(polygon(
                    x, y - s * 1.1f, x + s * 1.1f, y - s * 0.1f, x + s * 0.75f, y - s * 0.1f, x + s * 0.75f, y + s,
                    x - s * 0.75f, y + s, x - s * 0.75f, y - s * 0.1f, x - s * 1.1f, y - s * 0.1f,
                ), paint)
            }
        }
    }
}

/** HUD style: thin technical lines, cut corners and hatching. Pressed controls light up solid. */
class CyberPainter(theme: Theme, u: Float) : PadPainter(theme, u) {
    private val line = theme.controls
    private val dim = theme.tone(0.42f)
    private val faint = theme.tone(0.2f)
    private val octagon = Path()

    private fun octagon(x: Float, y: Float, r: Float) = octagon.apply {
        rewind()
        for (i in 0 until 8) {
            val a = Math.PI / 8 + i * Math.PI / 4
            val px = x + r * cos(a).toFloat()
            val py = y + r * sin(a).toFloat()
            if (i == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }

    private fun arc(c: Canvas, x: Float, y: Float, r: Float, start: Float, sweep: Float) {
        box.set(x - r, y - r, x + r, y + r)
        c.drawArc(box, start, sweep, false, paint)
    }

    /** 45 degree stripes filling [r], the signature texture of the style. */
    private fun hatch(c: Canvas, r: RectF, color: Int, gap: Float, width: Float) {
        c.save()
        c.clipRect(r)
        stroke(color, width)
        var x = r.left - r.height()
        while (x < r.right) {
            c.drawLine(x, r.bottom, x + r.height(), r.top, paint)
            x += gap * u
        }
        c.restore()
    }

    override fun backdrop(c: Canvas, w: Float, h: Float, area: RectF, state: PadState) {
        c.drawColor(theme.background)
        val mid = area.centerX()
        fun y(v: Float) = area.top + v * u

        stroke(faint, 0.25f)
        val step = 12.5f * u
        var gx = mid % step
        while (gx < w) {
            var gy = area.top % step
            while (gy < h) {
                c.drawLine(gx - 0.8f * u, gy, gx + 0.8f * u, gy, paint)
                c.drawLine(gx, gy - 0.8f * u, gx, gy + 0.8f * u, paint)
                gy += step
            }
            gx += step
        }

        for (side in intArrayOf(-1, 1)) {
            val edge = if (side < 0) area.left else area.right
            // Trace from the shoulder down to the middle of the controller.
            stroke(dim, 0.3f)
            path.rewind()
            path.moveTo(edge - side * 45.5f * u, y(23f))
            path.lineTo(edge - side * 49f * u, y(23f))
            path.lineTo(edge - side * 53f * u, y(27f))
            path.lineTo(edge - side * 53f * u, y(52f))
            c.drawPath(path, paint)
            fill(line)
            c.drawCircle(edge - side * 53f * u, y(52f), 0.8f * u, paint)
            // Frame bracket along the edge of the screen.
            stroke(dim, 0.35f)
            path.rewind()
            path.moveTo(edge - side * 6f * u, y(98f))
            path.lineTo(edge - side * 3f * u, y(98f))
            path.lineTo(edge - side * 1f * u, y(96f))
            path.lineTo(edge - side * 1f * u, y(72f))
            c.drawPath(path, paint)
            stroke(line, 0.9f)
            c.drawLine(edge - side * 1f * u, y(80f), edge - side * 1f * u, y(90f), paint)
        }

        // Live stick readout.
        fun readout(value: Float) = "%+04d".format((value * 100).toInt())
        text(c, "L ${readout(state.lx)} ${readout(state.ly)}", mid, y(91f), 3.2f, dim, face = theme.regular)
        text(c, "R ${readout(state.rx)} ${readout(state.ry)}", mid, y(95.5f), 3.2f, dim, face = theme.regular)
        box.set(mid - 9 * u, y(84f), mid + 9 * u, y(86.5f))
        hatch(c, box, dim, 2f, 0.8f)
    }

    override fun button(c: Canvas, b: Button, pressed: Float) {
        c.drawPath(octagon(b.x, b.y, b.r), fill(lit(theme.background, pressed)))
        c.drawPath(octagon, stroke(lit(line, pressed), if (b.isFace) 0.7f else 0.45f))
        if (b.isFace) {
            stroke(dim, 0.3f)
            val outward = when (b.bit) {
                Btn.B -> 0f
                Btn.A -> 90f
                Btn.X -> 180f
                else -> 270f
            }
            arc(c, b.x, b.y, b.r * 1.16f, outward - 40, 80f)
        }
        glyph(c, b.glyph, b.x, b.y, b.r, litInk(line, pressed))
    }

    override fun plate(c: Canvas, p: Plate, pressed: Float) {
        val r = p.bounds
        c.drawPath(theme.panel(r, 3f * u, path), fill(lit(theme.background, pressed)))
        c.drawPath(path, stroke(lit(line, pressed), 0.45f))
        val ink = litInk(line, pressed)
        if (p.bit == Btn.TOUCHPAD) {
            text(c, p.label, p.x, p.y, 3f, litInk(dim, pressed), face = theme.regular)
            // Viewfinder corners.
            stroke(ink, 0.7f)
            for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
                val x = p.x + sx * (r.width() / 2 - 3.5f * u)
                val y = p.y + sy * (r.height() / 2 - 3.5f * u)
                c.drawLine(x, y, x - sx * 3f * u, y, paint)
                c.drawLine(x, y, x, y - sy * 3f * u, paint)
            }
        } else {
            text(c, p.label, p.x, p.y, 5f, ink)
        }
    }

    override fun trigger(c: Canvas, t: Trigger, value: Float) {
        val r = t.bounds
        theme.panel(r, 4f * u, path)
        c.drawPath(path, fill(theme.background))
        // The outer end carries hatching; the pull fills the panel from there inwards.
        c.save()
        c.clipPath(path)
        val end = 13f * u
        box.set(if (t.left) r.left else r.right - end, r.top, if (t.left) r.left + end else r.right, r.bottom)
        hatch(c, RectF(box), dim, 2.4f, 1f)
        val fill = r.width() * value
        box.set(if (t.left) r.left else r.right - fill, r.top, if (t.left) r.left + fill else r.right, r.bottom)
        c.drawRect(box, fill(theme.accent))
        c.restore()
        theme.panel(r, 4f * u, path)
        c.drawPath(path, stroke(line, 0.45f))
        text(c, t.label, t.x, t.y, 6.5f, if (value > 0.5f) theme.on(theme.accent) else line)
    }

    override fun stick(c: Canvas, s: Stick, dx: Float, dy: Float, held: Float) {
        c.drawCircle(s.x, s.y, s.r, fill(theme.background))
        stroke(faint, 0.4f)
        c.drawCircle(s.x, s.y, s.r, paint)
        c.drawCircle(s.x, s.y, s.r * 0.8f, paint)
        for (i in 0 until 36) {
            val a = i * Math.PI / 18
            val inner = s.r * if (i % 9 == 0) 0.84f else 0.91f
            c.drawLine(
                s.x + inner * cos(a).toFloat(), s.y + inner * sin(a).toFloat(),
                s.x + s.r * 0.96f * cos(a).toFloat(), s.y + s.r * 0.96f * sin(a).toFloat(), paint,
            )
        }
        stroke(line, 0.8f)
        for (i in 0 until 4) arc(c, s.x, s.y, s.r, 25f + i * 90, 40f)

        val tilt = hypot(dx, dy)
        if (tilt > 0) {
            stroke(theme.accent, 2f)
            val angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
            val sweep = 20 + 50 * tilt
            arc(c, s.x, s.y, s.r * 0.88f, angle - sweep / 2, sweep)
        }

        val x = s.x + dx * s.travel * 0.6f
        val y = s.y + dy * s.travel * 0.6f
        val k = s.r * 0.52f * grown(held)
        c.drawPath(octagon(x, y, k), stroke(theme.background, 2f)) // keeps it apart from the tilt arc
        c.drawPath(octagon, fill(lit(theme.background, held)))
        c.drawPath(octagon, stroke(lit(line, held), 0.7f))
        val ink = litInk(line, held)
        stroke(ink, 0.45f)
        c.drawCircle(x, y, k * 0.6f, paint)
        for ((ax, ay) in AXES) {
            c.drawLine(x + ax * k * 0.2f, y + ay * k * 0.2f, x + ax * k * 0.45f, y + ay * k * 0.45f, paint)
        }
    }

    override fun dpad(c: Canvas, d: DPad, arms: FloatArray) {
        val r = d.r
        stroke(faint, 0.4f)
        c.drawCircle(d.x, d.y, r, paint)
        stroke(line, 0.8f)
        for (i in 0 until 4) arc(c, d.x, d.y, r, 35f + i * 90, 20f)
        val w = r * 0.31f // half width of an arm
        val gap = r * 0.07f
        for ((i, axis) in AXES.withIndex()) {
            val pressed = arms[i]
            c.save()
            c.rotate(axis.angle, d.x, d.y)
            // An arm pointing right: tapered towards the centre, cut corners outside.
            polygon(
                d.x + gap, d.y, d.x + gap + w, d.y - w, d.x + r * 0.78f, d.y - w, d.x + r * 0.92f, d.y - w * 0.55f,
                d.x + r * 0.92f, d.y + w * 0.55f, d.x + r * 0.78f, d.y + w, d.x + gap + w, d.y + w,
            )
            c.drawPath(path, fill(lit(theme.background, pressed)))
            c.drawPath(path, stroke(lit(line, pressed), 0.5f))
            stroke(litInk(line, pressed), 0.8f)
            val tip = d.x + r * 0.72f
            c.drawLine(tip - w * 0.45f, d.y - w * 0.45f, tip, d.y, paint)
            c.drawLine(tip - w * 0.45f, d.y + w * 0.45f, tip, d.y, paint)
            c.restore()
        }
    }

    override fun menu(c: Canvas, m: MenuPlate, text: String, connected: Float) {
        val r = m.bounds
        val cut = 5f * u
        // Hangs from the top edge like the title bars in HUD kits.
        polygon(r.left, r.top, r.right, r.top, r.right - cut, r.bottom, r.left + cut, r.bottom)
        c.drawPath(path, fill(Theme.blend(theme.background, line, connected)))
        c.drawPath(path, stroke(Theme.blend(dim, line, connected), 0.4f))
        val ink = Theme.blend(line, theme.background, connected)
        text(c, text.uppercase(), m.x + 3.5f * u, m.y, 3.4f, ink)
        stroke(ink, 0.6f)
        bars(c, r.left + 9f * u, m.y, 1.8f * u)
        stroke(line, 0.9f)
        c.drawLine(r.left, r.top, r.right, r.top, paint)
    }
}

/** Flat style: solid tonal shapes with round corners, no outlines. */
class FlatPainter(theme: Theme, u: Float) : PadPainter(theme, u) {
    private val body = theme.tone(0.1f)
    private val well = theme.tone(0.18f)
    private val key = theme.tone(0.26f)
    private val ink = theme.controls

    override fun backdrop(c: Canvas, w: Float, h: Float, area: RectF, state: PadState) {
        c.drawColor(theme.background)
        box.set(area.left + u, area.top + u, area.right - u, area.bottom - u)
        c.drawRoundRect(box, 8 * u, 8 * u, fill(body))
    }

    override fun button(c: Canvas, b: Button, pressed: Float) {
        c.drawCircle(b.x, b.y, b.r, fill(lit(key, pressed)))
        glyph(c, b.glyph, b.x, b.y, b.r, litInk(ink, pressed))
    }

    override fun plate(c: Canvas, p: Plate, pressed: Float) {
        val corner = min(p.bounds.height() / 2, 6 * u)
        c.drawRoundRect(p.bounds, corner, corner, fill(lit(key, pressed)))
        val touchpad = p.bit == Btn.TOUCHPAD
        text(
            c, if (touchpad) "Touchpad" else p.label, p.x, p.y, if (touchpad) 3.4f else 5f,
            litInk(ink, pressed),
        )
    }

    override fun trigger(c: Canvas, t: Trigger, value: Float) {
        val r = t.bounds
        path.rewind()
        path.addRoundRect(r, 6 * u, 6 * u, Path.Direction.CW)
        c.drawPath(path, fill(key))
        if (value > 0) {
            c.save()
            c.clipPath(path)
            c.drawRect(r.left, r.top, r.right, r.top + r.height() * value, fill(theme.accent))
            c.restore()
        }
        text(c, t.label, t.x, t.y, 6f, if (value > 0.5f) theme.on(theme.accent) else ink)
    }

    override fun stick(c: Canvas, s: Stick, dx: Float, dy: Float, held: Float) {
        c.drawCircle(s.x, s.y, s.r, fill(well))
        val x = s.x + dx * s.travel * 0.7f
        val y = s.y + dy * s.travel * 0.7f
        val k = s.r * grown(held)
        c.drawCircle(x, y, k * 0.56f, fill(lit(theme.tone(0.8f), held)))
        c.drawCircle(x, y, k * 0.4f, fill(Theme.blend(theme.tone(0.7f), Theme.blend(theme.accent, theme.background, 0.12f), held)))
    }

    override fun dpad(c: Canvas, d: DPad, arms: FloatArray) {
        c.drawCircle(d.x, d.y, d.r, fill(well))
        val w = d.r * 0.27f
        val long = d.r * 0.8f
        val corner = d.r * 0.14f
        fill(key)
        c.drawRoundRect(d.x - long, d.y - w, d.x + long, d.y + w, corner, corner, paint)
        c.drawRoundRect(d.x - w, d.y - long, d.x + w, d.y + long, corner, corner, paint)
        for ((i, axis) in AXES.withIndex()) {
            val pressed = arms[i]
            c.save()
            c.rotate(axis.angle, d.x, d.y)
            if (pressed > 0) c.drawRoundRect(d.x + w, d.y - w, d.x + long, d.y + w, corner, corner, fill(lit(key, pressed)))
            val tip = d.x + d.r * 0.66f
            c.drawPath(
                polygon(tip, d.y, tip - w * 0.6f, d.y - w * 0.45f, tip - w * 0.6f, d.y + w * 0.45f),
                fill(litInk(ink, pressed)),
            )
            c.restore()
        }
    }

    override fun menu(c: Canvas, m: MenuPlate, text: String, connected: Float) {
        val r = m.bounds
        val fill = Theme.blend(theme.background, ink, connected)
        c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill(fill))
        val on = Theme.blend(ink, theme.background, connected)
        text(c, text, m.x + 3f * u, m.y, 3.6f, on)
        stroke(on, 0.6f)
        bars(c, r.left + 7f * u, m.y, 1.8f * u)
    }
}

private class Axis(val x: Float, val y: Float, val angle: Float) {
    operator fun component1() = x
    operator fun component2() = y
}

private val AXES = listOf(Axis(1f, 0f, 0f), Axis(0f, 1f, 90f), Axis(-1f, 0f, 180f), Axis(0f, -1f, 270f))
/** In the order of [AXES]. */
val ARMS = intArrayOf(Btn.RIGHT, Btn.DOWN, Btn.LEFT, Btn.UP)
