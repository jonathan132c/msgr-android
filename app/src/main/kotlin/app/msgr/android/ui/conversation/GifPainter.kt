package app.msgr.android.ui.conversation

import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import kotlin.math.roundToInt

/**
 * Draws a GIF's [drawable] (MSGR-5.14-ANDROID) as a Compose [Painter], so the bubble keeps Compose's click and
 * semantics: each frame the drawable asks for re-reads a state counter, which redraws it. Remembered with the
 * composition — the animation starts when the bubble enters it and stops (callbacks dropped) when it leaves, so an
 * off-screen GIF costs no frames. Main thread only.
 */
internal class GifPainter(
    private val drawable: Drawable,
) : Painter(),
    RememberObserver {
    private var frames by mutableIntStateOf(0)
    private val main = Handler(Looper.getMainLooper())

    // Held here: Drawable.setCallback keeps only a weak reference.
    private val callback =
        object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) {
                frames++
            }

            override fun scheduleDrawable(
                who: Drawable,
                what: Runnable,
                `when`: Long,
            ) {
                main.postAtTime(what, `when`.coerceAtLeast(SystemClock.uptimeMillis()))
            }

            override fun unscheduleDrawable(
                who: Drawable,
                what: Runnable,
            ) {
                main.removeCallbacks(what)
            }
        }

    override val intrinsicSize: Size
        get() {
            val width = drawable.intrinsicWidth
            val height = drawable.intrinsicHeight
            return if (width > 0 && height > 0) Size(width.toFloat(), height.toFloat()) else Size.Unspecified
        }

    override fun DrawScope.onDraw() {
        // Reading the counter subscribes this draw to it, so each frame the drawable requests redraws (never negative).
        if (frames < 0) return
        drawIntoCanvas { canvas ->
            drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawable.draw(canvas.nativeCanvas)
        }
    }

    override fun onRemembered() {
        drawable.callback = callback
        drawable.setVisible(true, true)
        (drawable as? Animatable)?.start()
    }

    override fun onForgotten() = stop()

    override fun onAbandoned() = stop()

    private fun stop() {
        (drawable as? Animatable)?.stop()
        drawable.setVisible(false, false)
        drawable.callback = null
        main.removeCallbacksAndMessages(null)
    }
}
