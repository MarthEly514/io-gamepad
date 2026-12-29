package dev.ely.gamepad

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets

/** The controller itself: multi-touch in, [PadState] out. */
@SuppressLint("ViewConstructor")
class PadView(
    context: Context,
    private val settings: Settings,
    private val onState: (PadState) -> Unit,
    private val onMenu: () -> Unit,
) : View(context) {
    private class Finger(val control: Control, var x: Float, var y: Float)

    private val fingers = HashMap<Int, Finger>()
    private var controls = emptyList<Control>()
    private var area = RectF()
    private var painter: PadPainter? = null
    private val easing = Easing(ValueAnimator::areAnimatorsEnabled) // off when the phone is set to remove animations

    private val touchpad = Touchpad(
        TOUCH_SPEED / resources.displayMetrics.density, ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
    )
    private val holdTouch = Runnable { touchpad.hold(); update() }
    private val endTap = Runnable { touchpad.release(); update() }

    var state = PadState(settings.layout)
        private set
    var status = LinkStatus(false, "")
        set(value) {
            field = value
            invalidate()
        }

    init {
        contentDescription = "Gamepad"
    }

    /** Call after the settings or the size changed. */
    fun rebuild() {
        if (width == 0) return
        val cutout = rootWindowInsets?.displayCutout
        area = RectF(
            (cutout?.safeInsetLeft ?: 0).toFloat(), (cutout?.safeInsetTop ?: 0).toFloat(),
            (width - (cutout?.safeInsetRight ?: 0)).toFloat(), (height - (cutout?.safeInsetBottom ?: 0)).toFloat(),
        )
        // On screens squarer than 16:9 the width is what runs out first.
        val u = minOf(area.height() / 100, area.width() / 176)
        area.top = area.bottom - 100 * u - (area.height() - 100 * u) / 2
        area.bottom = area.top + 100 * u
        controls = arrange(settings.layout, area, u)
        val theme = Theme(settings, context.assets)
        painter = if (theme.cyber) CyberPainter(theme, u) else FlatPainter(theme, u)
        release()
    }

    /** Lets go of everything, for when touches will stop arriving. */
    fun release() {
        fingers.clear()
        stopTouch()
        update()
        invalidate()
    }

    private fun stopTouch() {
        removeCallbacks(holdTouch)
        removeCallbacks(endTap)
        touchpad.release()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rebuild()
        // A thumb on the edge of the screen must not trigger the back gesture.
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        post(::rebuild)
        return super.onApplyWindowInsets(insets)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val i = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                controlAt(event.getX(i), event.getY(i))?.let {
                    fingers[event.getPointerId(i)] = Finger(it, event.getX(i), event.getY(i))
                    if (it.isTouchpad) {
                        stopTouch()
                        touchpad.down(event.getX(i), event.getY(i))
                        postDelayed(holdTouch, HOLD_AFTER)
                    }
                }
            MotionEvent.ACTION_MOVE -> for (p in 0 until event.pointerCount) {
                fingers[event.getPointerId(p)]?.apply {
                    x = event.getX(p)
                    y = event.getY(p)
                    if (control.isTouchpad) touchpad.move(x, y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val finger = fingers.remove(event.getPointerId(i))
                if (finger?.control is MenuPlate && finger.control.reach(event.getX(i), event.getY(i)) <= 1) {
                    release()
                    onMenu()
                }
                if (finger?.control?.isTouchpad == true) {
                    removeCallbacks(holdTouch)
                    if (touchpad.up()) postDelayed(endTap, TAP_LENGTH)
                }
            }
            MotionEvent.ACTION_CANCEL -> release()
        }
        update()
        if (event.actionMasked != MotionEvent.ACTION_MOVE) invalidate() // a held stick looks different
        return true
    }

    /** The nearest control, with some forgiveness around its edge. A held stick takes no second finger. */
    private fun controlAt(x: Float, y: Float) = controls
        .filter { control -> fingers.values.none { it.control === control && control !is Button } }
        .minByOrNull { it.reach(x, y) }
        ?.takeIf { it.reach(x, y) <= 1.3f }

    private fun update() {
        var buttons = if (touchpad.pressed) Btn.TOUCHPAD else 0
        var left = 0f to 0f
        var right = 0f to 0f
        var lt = 0f
        var rt = 0f
        for (finger in fingers.values) {
            when (val control = finger.control) {
                // Sliding between face buttons moves the press, and touching two at once holds both.
                is Button -> if (control.isFace) {
                    controls.forEach {
                        if (it is Button && it.isFace && it.reach(finger.x, finger.y) <= 1.15f) buttons = buttons or it.bit
                    }
                } else {
                    buttons = buttons or control.bit
                }
                is Plate -> if (!control.isTouchpad) buttons = buttons or control.bit
                is DPad -> buttons = buttons or control.buttons(finger.x, finger.y)
                is Stick -> control.deflection(finger.x, finger.y).let { if (control.left) left = it else right = it }
                is Trigger -> control.pull(finger.y, settings.analogTriggers).let { if (control.left) lt = it else rt = it }
                is MenuPlate -> {}
            }
        }
        val new = PadState(settings.layout, buttons, left.first, left.second, right.first, right.second, lt, rt, touchpad.x, touchpad.y)
        if (new == state) return
        val pressed = new.buttons and state.buttons.inv() != 0 ||
            (new.lt > 0 && state.lt == 0f) || (new.rt > 0 && state.rt == 0f)
        if (settings.haptics && pressed) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        state = new
        onState(new)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val painter = painter ?: return
        easing.nextFrame()
        painter.backdrop(canvas, width.toFloat(), height.toFloat(), area, state)
        for (control in controls) {
            val held = fingers.values.any { it.control === control }
            when (control) {
                is Button -> painter.button(canvas, control, control.press(state.buttons and control.bit != 0))
                is Plate -> painter.plate(
                    canvas, control, control.press(state.buttons and control.bit != 0 || control.isTouchpad && held),
                )
                is Trigger -> painter.trigger(canvas, control, control.ease(0, if (control.left) state.lt else state.rt))
                is Stick -> {
                    val time = if (held) FOLLOW else LET_GO
                    painter.stick(
                        canvas, control,
                        easing.step(control.shown, 1, if (control.left) state.lx else state.rx, time),
                        easing.step(control.shown, 2, if (control.left) state.ly else state.ry, time),
                        control.press(held),
                    )
                }
                is DPad -> {
                    ARMS.forEachIndexed { i, bit -> control.ease(i, if (state.buttons and bit != 0) 1f else 0f) }
                    painter.dpad(canvas, control, control.shown)
                }
                is MenuPlate -> painter.menu(
                    canvas, control, "${settings.mode.short}  ${summary()}", control.press(status.connected),
                )
            }
        }
        if (easing.moving) postInvalidateOnAnimation()
    }

    private fun Control.press(on: Boolean) = ease(0, if (on) 1f else 0f)

    /** Quick to light up, slower to fade. */
    private fun Control.ease(i: Int, target: Float) =
        easing.step(shown, i, target, if (target > shown[i]) PRESS else LET_GO)

    private fun summary() = when {
        !status.connected -> "Not connected"
        status.latency != null -> "${status.latency} ms"
        else -> "Connected"
    }

    private companion object {
        const val TOUCH_SPEED = 2.5f // mouse counts per dp
        const val HOLD_AFTER = 300L
        const val TAP_LENGTH = 60L

        // Animation speeds in ms, see Easing.
        const val FOLLOW = 10f
        const val PRESS = 35f
        const val LET_GO = 80f
    }
}
