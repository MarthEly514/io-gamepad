package dev.ely.gamepad

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

abstract class Shape(protected val dp: Float) : Drawable() {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val path = Path()
    protected val box = RectF()

    protected fun fill(color: Int) = paint.apply {
        style = Paint.Style.FILL
        this.color = color
    }

    protected fun stroke(color: Int, width: Float) = paint.apply {
        style = Paint.Style.STROKE
        strokeWidth = width * dp
        this.color = color
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The box behind every tappable thing in the menu. */
class PanelDrawable(private val theme: Theme, dp: Float, private val fill: Int?, private val outline: Int?) : Shape(dp) {
    override fun draw(canvas: Canvas) {
        box.set(bounds)
        box.inset(dp, dp)
        theme.panel(box, if (theme.cyber) 8 * dp else 22 * dp, path)
        fill?.let { canvas.drawPath(path, fill(it)) }
        outline?.let { canvas.drawPath(path, stroke(it, 1f)) }
    }
}

/** A color to pick; the chosen one has a ring around it. */
class SwatchDrawable(private val theme: Theme, dp: Float, private val color: Int, private val chosen: Boolean) : Shape(dp) {
    override fun draw(canvas: Canvas) {
        box.set(bounds)
        box.inset(7 * dp, 7 * dp)
        theme.panel(box, if (theme.cyber) 6 * dp else box.width() / 2, path)
        canvas.drawPath(path, fill(color))
        canvas.drawPath(path, stroke(theme.tone(0.4f), 1f))
        if (chosen) {
            box.inset(-5 * dp, -5 * dp)
            theme.panel(box, if (theme.cyber) 8 * dp else box.width() / 2, path)
            canvas.drawPath(path, stroke(theme.controls, 2f))
        }
    }
}

/** Entry of the cyberpunk main menu: cut plate on a ruled line, with a hatched tab when selected. */
class NavDrawable(private val theme: Theme, dp: Float, private val selected: Boolean) : Shape(dp) {
    override fun draw(canvas: Canvas) {
        val tab = 20 * dp
        box.set(bounds.left + dp, bounds.top + dp, bounds.right - tab, bounds.bottom - 6 * dp)
        val cut = 9 * dp
        path.rewind()
        path.moveTo(box.left, box.top)
        path.lineTo(box.right, box.top)
        path.lineTo(box.right, box.bottom - cut)
        path.lineTo(box.right - cut, box.bottom)
        path.lineTo(box.left, box.bottom)
        path.close()
        if (selected) canvas.drawPath(path, fill(theme.accent))
        else {
            canvas.drawPath(path, fill(theme.background))
            canvas.drawPath(path, stroke(theme.tone(0.3f), 1f))
        }

        stroke(theme.tone(0.45f), 1f)
        val rule = bounds.bottom - 2 * dp
        canvas.drawLine(box.left, rule, box.right - cut, rule, paint)
        stroke(theme.controls, 2f)
        canvas.drawLine(box.left, rule, box.left + (if (selected) 48 else 20) * dp, rule, paint)

        canvas.save()
        canvas.clipRect(box.right + 5 * dp, box.top, bounds.right.toFloat(), box.bottom)
        stroke(theme.tone(if (selected) 0.9f else 0.25f), 2.5f)
        var y = box.top
        while (y < box.bottom + tab) {
            canvas.drawLine(box.right, y + 5 * dp, bounds.right.toFloat(), y - 10 * dp, paint)
            y += 7 * dp
        }
        canvas.restore()
    }
}

class MenuBackdrop(private val theme: Theme, dp: Float) : Shape(dp) {
    override fun draw(canvas: Canvas) {
        canvas.drawColor(theme.background)
        if (!theme.cyber) return
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        stroke(theme.tone(0.05f), 22f)
        var x = -h
        while (x < w) {
            canvas.drawLine(x, h, x + h, 0f, paint)
            x += 90 * dp
        }
    }
}
