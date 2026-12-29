package dev.ely.gamepad

import android.content.res.AssetManager
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.min

/** The chosen skin and colors, and the few drawing primitives everything is built from. */
class Theme(settings: Settings, assets: AssetManager) {
    val cyber = settings.skin == Skin.CYBERPUNK
    val background = settings.background
    val controls = settings.controls
    val accent = settings.accent

    val regular = font(assets, 400)
    val strong = font(assets, if (cyber) 600 else 500)

    private fun font(assets: AssetManager, weight: Int): Typeface =
        Typeface.Builder(assets, if (cyber) "fonts/tektur.ttf" else "fonts/outfit.ttf")
            .setFontVariationSettings("'wght' $weight").build()

    /** The controls color faded into the background, as a solid color. */
    fun tone(amount: Float): Int = blend(background, controls, amount)

    /** The base color that reads best on top of [color]. */
    fun on(color: Int) =
        if (contrast(background, color) >= contrast(controls, color)) background else controls

    /** Panel outline: cut corners for cyberpunk, round ones for flat. */
    fun panel(rect: RectF, corner: Float, path: Path = Path()): Path = path.apply {
        rewind()
        if (cyber) {
            val c = min(corner, min(rect.width(), rect.height()) / 2)
            moveTo(rect.left + c, rect.top)
            lineTo(rect.right, rect.top)
            lineTo(rect.right, rect.bottom - c)
            lineTo(rect.right - c, rect.bottom)
            lineTo(rect.left, rect.bottom)
            lineTo(rect.left, rect.top + c)
            close()
        } else {
            addRoundRect(rect, corner, corner, Path.Direction.CW)
        }
    }

    companion object {
        /** Lowest contrast at which the controls still stand out. */
        const val MIN_CONTRAST = 2.5f

        fun blend(from: Int, to: Int, amount: Float): Int {
            fun mix(a: Int, b: Int) = (a + (b - a) * amount).toInt()
            return Color.rgb(
                mix(Color.red(from), Color.red(to)),
                mix(Color.green(from), Color.green(to)),
                mix(Color.blue(from), Color.blue(to)),
            )
        }

        fun contrast(a: Int, b: Int): Float {
            val x = Color.luminance(a) + 0.05f
            val y = Color.luminance(b) + 0.05f
            return max(x, y) / min(x, y)
        }
    }
}
