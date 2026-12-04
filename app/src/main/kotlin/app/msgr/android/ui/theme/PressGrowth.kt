package app.msgr.android.ui.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/*
 * The press growth (MSGR-27.2-ANDROID), design/msgr/DesignSystem.dc.html's
 *   .pg:active::before { inset: -1px; border-radius: calc(var(--pr) + 1px) }
 *   transition: inset .2s cubic-bezier(.2,.9,.3,1.25)   (a short ease with a slight overshoot)
 * as pure geometry and one spring, so the 1dp growth, the corner and the timing test on the JVM. The nodes that draw
 * it live in PressIndication.kt.
 */

/** The shared press growth: 1dp outward per side, corner radius +1dp, on a ~200 ms slightly-overshooting spring. */
object PressGrowth {
    /** How far the pressed shape grows outward on every side. */
    const val GROWTH_DP = 1f

    /** How much every rounded corner's radius grows. */
    const val CORNER_GROWTH_DP = 1f

    /** Below 1, so the spring overshoots slightly, like the design's cubic-bezier(.2,.9,.3,1.25). */
    const val DAMPING_RATIO = 0.65f

    /** With [DAMPING_RATIO], settles to within [SETTLE_THRESHOLD] of its target in about 200 ms ([settleMillis]). */
    const val STIFFNESS = 1250f

    /** The progress distance counted as settled: 1 % of the 0..1 press progress. */
    const val SETTLE_THRESHOLD = 0.01f

    /** The corner of an unfilled, non-square control's raised press shape (the design's ghost buttons, --pr: 12px). */
    const val GHOST_CORNER_DP = 12f

    /** The focus ring's width, drawn just outside a focused control's rest shape in the flat accent. */
    const val FOCUS_RING_DP = 2f

    /** The spring every press indication animates its progress with. */
    fun <T> animationSpec(): SpringSpec<T> = spring(dampingRatio = DAMPING_RATIO, stiffness = STIFFNESS)

    /** The progress a press drives toward: 1 while held, 0 once released or cancelled. */
    fun target(pressed: Boolean): Float = if (pressed) 1f else 0f

    /** Whether a press change animates (true) or applies at once, as when the animator duration scale is 0. */
    fun animates(animatorDurationScale: Float): Boolean = animatorDurationScale != 0f

    /**
     * When the spring's envelope e^(-ζωt) has decayed to [threshold] of the travel (unit mass, ω = √stiffness): the
     * time after which the drawn growth stays within [threshold] of where it ends.
     */
    fun settleMillis(
        dampingRatio: Float = DAMPING_RATIO,
        stiffness: Float = STIFFNESS,
        threshold: Float = SETTLE_THRESHOLD,
    ): Double = -ln(threshold.toDouble()) / (dampingRatio * sqrt(stiffness.toDouble())) * MILLIS

    /** The spring's first overshoot past its target as a fraction of the travel: e^(-πζ/√(1-ζ²)), 0 when ζ ≥ 1. */
    fun overshootFraction(dampingRatio: Float = DAMPING_RATIO): Double {
        if (dampingRatio >= 1f) return 0.0
        val zeta = dampingRatio.toDouble()
        return exp(-PI * zeta / sqrt(1 - zeta * zeta))
    }

    /**
     * The [rest] outline grown by [progress] x [growthPx] on every side about its centre, each rounded corner's radius
     * by [progress] x [cornerGrowthPx]. A rectangle stays square-cornered; a generic path is scaled about its centre.
     */
    fun grow(
        rest: Outline,
        progress: Float,
        growthPx: Float,
        cornerGrowthPx: Float,
    ): Outline {
        if (progress == 0f) return rest
        val g = progress * growthPx
        return when (rest) {
            is Outline.Rectangle -> Outline.Rectangle(grownRect(rest.rect, g))
            is Outline.Rounded -> Outline.Rounded(grownRoundRect(rest.roundRect, g, progress * cornerGrowthPx))
            is Outline.Generic -> Outline.Generic(grownPath(rest.path, g))
        }
    }

    /** [rect] with [by] px added outward on every side. */
    fun grownRect(
        rect: Rect,
        by: Float,
    ): Rect = Rect(rect.left - by, rect.top - by, rect.right + by, rect.bottom + by)

    /** [rect] grown by [by] px on every side and each corner radius by [cornerBy] px (a 0 corner stays 0). */
    fun grownRoundRect(
        rect: RoundRect,
        by: Float,
        cornerBy: Float,
    ): RoundRect {
        fun CornerRadius.grown() = if (x == 0f && y == 0f) this else CornerRadius(x + cornerBy, y + cornerBy)
        return RoundRect(
            left = rect.left - by,
            top = rect.top - by,
            right = rect.right + by,
            bottom = rect.bottom + by,
            topLeftCornerRadius = rect.topLeftCornerRadius.grown(),
            topRightCornerRadius = rect.topRightCornerRadius.grown(),
            bottomRightCornerRadius = rect.bottomRightCornerRadius.grown(),
            bottomLeftCornerRadius = rect.bottomLeftCornerRadius.grown(),
        )
    }

    private fun grownPath(
        path: Path,
        by: Float,
    ): Path {
        val bounds = path.getBounds()
        if (bounds.width <= 0f || bounds.height <= 0f) return path
        val centre: Offset = bounds.center
        val matrix =
            Matrix().apply {
                translate(centre.x, centre.y)
                scale((bounds.width + 2 * by) / bounds.width, (bounds.height + 2 * by) / bounds.height)
                translate(-centre.x, -centre.y)
            }
        return Path().apply {
            addPath(path)
            transform(matrix)
        }
    }

    private const val MILLIS = 1000.0
}
