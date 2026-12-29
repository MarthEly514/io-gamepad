package dev.ely.gamepad

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.exp

/** Runs [change] and dissolves from how the view looked before. Touches already reach the new state. */
fun View.dissolve(change: () -> Unit) {
    if (!isLaidOut || width == 0 || height == 0 || !ValueAnimator.areAnimatorsEnabled()) return change()
    val before = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    draw(Canvas(before))
    change()
    val old = BitmapDrawable(resources, before)
    old.setBounds(0, 0, width, height)
    overlay.add(old)
    ValueAnimator.ofInt(255, 0).apply {
        duration = 200
        addUpdateListener { old.alpha = it.animatedValue as Int }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) = overlay.remove(old)
        })
        start()
    }
}

/** Moves drawn values towards their targets, a bit per frame. Only for the eye: input never waits for it. */
class Easing(private val enabled: () -> Boolean) {
    private var last = 0L
    private var elapsed = 0f

    /** Whether something is still on its way and another frame is needed. */
    var moving = false
        private set

    fun nextFrame(now: Long = SystemClock.uptimeMillis()) {
        // After a pause the first step is one ordinary frame, not the whole pause.
        elapsed = if (moving) (now - last).coerceIn(1, 32).toFloat() else 16f
        last = now
        moving = false
    }

    /** Eases [values] at [i], covering two thirds of the way in [time] ms. */
    fun step(values: FloatArray, i: Int, target: Float, time: Float): Float {
        val gap = target - values[i]
        if (abs(gap) < 0.005f || !enabled()) {
            values[i] = target
        } else {
            values[i] += gap * (1 - exp(-elapsed / time))
            moving = true
        }
        return values[i]
    }
}
