package app.msgr.android.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.abs

/** MSGR-27.11-ANDROID: the shared accent fade's stops and its 135deg, RTL-mirrored geometry, pure so no emulator. */
class AccentFillTest {
    @Test
    fun `the fade runs from accent1 to accent2 in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            assertEquals(listOf(palette.accent1, palette.accent2), accentFillStops(palette), "isDark=${palette.isDark}")
        }
    }

    @Test
    fun `an entering fill starts from the flat surface and ends on the fade`() {
        val start = accentFillStops(DarkPalette, progress = 0f)
        assertEquals(listOf(DarkPalette.surface, DarkPalette.surface), start, "progress 0")
        assertEquals(listOf(DarkPalette.accent1, DarkPalette.accent2), accentFillStops(DarkPalette, 1f), "progress 1")
    }

    @Test
    fun `left to right the line puts accent1 at the top-left corner and accent2 at the bottom-right`() {
        val size = Size(200f, 80f)
        val (start, end) = accentFillOffsets(size, LayoutDirection.Ltr)
        assertEquals(0f, fraction(Offset(0f, 0f), start, end), TOLERANCE, "top-left")
        assertEquals(1f, fraction(Offset(200f, 80f), start, end), TOLERANCE, "bottom-right")
        // 135deg: the line points down and to the right at 45deg whatever the box's shape.
        assertEquals(end.x - start.x, end.y - start.y, TOLERANCE, "135deg direction, start=$start end=$end")
    }

    @Test
    fun `right to left the line is mirrored so accent1 sits at the top-right start corner`() {
        val size = Size(200f, 80f)
        val (start, end) = accentFillOffsets(size, LayoutDirection.Rtl)
        assertEquals(0f, fraction(Offset(200f, 0f), start, end), TOLERANCE, "top-right (start in RTL)")
        assertEquals(1f, fraction(Offset(0f, 80f), start, end), TOLERANCE, "bottom-left (end in RTL)")
        // Not the left-to-right line: its top-left corner is mid-fade here.
        val ltrCorner = fraction(Offset(0f, 0f), start, end)
        assertEquals(true, abs(ltrCorner) > 0.1f, "top-left in RTL is at $ltrCorner, not accent1")
    }

    /** Where [point] projects on the gradient line from [start] (0) to [end] (1). */
    private fun fraction(
        point: Offset,
        start: Offset,
        end: Offset,
    ): Float {
        val line = end - start
        val rel = point - start
        return (rel.x * line.x + rel.y * line.y) / (line.x * line.x + line.y * line.y)
    }

    private companion object {
        const val TOLERANCE = 0.0001f
    }
}
