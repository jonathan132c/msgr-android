package app.msgr.android.ui.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-27.2-ANDROID: the shared press growth's spec — 1dp outward on every side about the centre, every rounded corner
 * +1dp, a spring of about 200 ms with a slight overshoot, and no animation when the animator duration scale is 0. Pure,
 * so no emulator; the drawn result is PressIndicationTest's.
 */
class PressGrowthTest {
    @Test
    fun `the growth is exactly one dp on every side and one dp on the corner`() {
        assertEquals(1f, PressGrowth.GROWTH_DP, "side growth dp")
        assertEquals(1f, PressGrowth.CORNER_GROWTH_DP, "corner growth dp")
    }

    @Test
    fun `a held press grows the rect by the growth on every side and keeps its centre`() {
        val rest = Rect(0f, 0f, 300f, 136.5f)
        val grown = PressGrowth.grownRect(rest, DENSITY * PressGrowth.GROWTH_DP)
        assertEquals(Rect(-2.625f, -2.625f, 302.625f, 139.125f), grown, "grown rect")
        assertEquals(rest.center, grown.center, "centre of rest $rest vs grown $grown")
        assertEquals(rest.width + 2 * DENSITY, grown.width, EPS, "width")
        assertEquals(rest.height + 2 * DENSITY, grown.height, EPS, "height")
    }

    @Test
    fun `progress scales the growth so half way is half a dp and zero is the rest shape`() {
        val rest = RoundRect(0f, 0f, 100f, 50f, CornerRadius(47.25f))
        val half = PressGrowth.grownRoundRect(rest, 0.5f * DENSITY, 0.5f * DENSITY)
        assertEquals(-1.3125f, half.left, EPS, "half-way left edge")
        assertEquals(47.25f + 1.3125f, half.topLeftCornerRadius.x, EPS, "half-way corner")
        val none = PressGrowth.grownRoundRect(rest, 0f, 0f)
        assertEquals(rest, none, "progress 0")
    }

    @Test
    fun `every rounded corner grows by one dp and a square corner stays square`() {
        val rest =
            RoundRect(
                left = 0f,
                top = 0f,
                right = 120f,
                bottom = 52f,
                topLeftCornerRadius = CornerRadius(47.25f),
                topRightCornerRadius = CornerRadius(47.25f),
                bottomRightCornerRadius = CornerRadius.Zero,
                bottomLeftCornerRadius = CornerRadius(10.5f),
            )
        val grown = PressGrowth.grownRoundRect(rest, DENSITY, DENSITY)
        assertEquals(CornerRadius(49.875f), grown.topLeftCornerRadius, "top-left")
        assertEquals(CornerRadius(49.875f), grown.topRightCornerRadius, "top-right")
        assertEquals(CornerRadius(13.125f), grown.bottomLeftCornerRadius, "bottom-left")
        assertEquals(CornerRadius.Zero, grown.bottomRightCornerRadius, "a square corner")
        val bounds = Rect(grown.left, grown.top, grown.right, grown.bottom)
        assertEquals(Rect(-2.625f, -2.625f, 122.625f, 54.625f), bounds, "bounds")
    }

    @Test
    fun `the spring settles in about two hundred ms`() {
        val settle = PressGrowth.settleMillis()
        assertTrue(settle in SETTLE_RANGE, "settle time $settle ms outside $SETTLE_RANGE")
    }

    @Test
    fun `the spring overshoots slightly`() {
        assertTrue(PressGrowth.DAMPING_RATIO < 1f, "damping ratio ${PressGrowth.DAMPING_RATIO} must be below 1")
        val overshoot = PressGrowth.overshootFraction()
        assertTrue(overshoot in OVERSHOOT_RANGE, "overshoot $overshoot outside $OVERSHOOT_RANGE")
        assertEquals(0.0, PressGrowth.overshootFraction(1f), "a critically damped spring does not overshoot")
    }

    @Test
    fun `the animation spec is that spring`() {
        val spec: SpringSpec<Float> = PressGrowth.animationSpec()
        assertEquals(PressGrowth.DAMPING_RATIO, spec.dampingRatio, "damping ratio")
        assertEquals(PressGrowth.STIFFNESS, spec.stiffness, "stiffness")
        // The spec really lands where it settles: duration measured by the animation engine itself.
        val nanos = spec.vectorize(Float.VectorConverter).getDurationNanos(
            initialValue = Float.VectorConverter.convertToVector(0f),
            targetValue = Float.VectorConverter.convertToVector(1f),
            initialVelocity = Float.VectorConverter.convertToVector(0f),
        )
        val millis = nanos / NANOS_PER_MILLI
        assertTrue(millis in ENGINE_RANGE, "engine-measured spring duration $millis ms outside $ENGINE_RANGE")
    }

    @Test
    fun `a press drives to one and a release back to zero`() {
        assertEquals(1f, PressGrowth.target(pressed = true), "pressed target")
        assertEquals(0f, PressGrowth.target(pressed = false), "released target")
    }

    @Test
    fun `an animator duration scale of zero applies the press without animation`() {
        assertFalse(PressGrowth.animates(0f), "scale 0")
        assertTrue(PressGrowth.animates(1f), "scale 1")
        assertTrue(PressGrowth.animates(0.5f), "scale 0.5")
    }

    private companion object {
        // mediumPhoneApi35's density, so the numbers read as the emulator's pixels.
        const val DENSITY = 2.625f
        const val EPS = 1e-4f
        const val NANOS_PER_MILLI = 1_000_000L
        val SETTLE_RANGE = 160.0..260.0
        val OVERSHOOT_RANGE = 0.01..0.15
        val ENGINE_RANGE = 120L..320L
    }
}
