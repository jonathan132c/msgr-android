package app.msgr.android.ui.theme

import androidx.compose.ui.unit.LayoutDirection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-27.18-ANDROID: the shared neutral fade's stops and its brush, pure so no emulator. The geometry is the accent
 * fade's (AccentFillTest pins accentFillOffsets' LTR corners and RTL mirror); this pins that the neutral brush reuses
 * it in the layout's direction rather than drawing its own line.
 */
class NeutralFillTest {
    @Test
    fun `the fade runs from neutral1 to neutral2 in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            assertEquals(
                listOf(palette.neutral1, palette.neutral2),
                neutralFillStops(palette),
                "isDark=${palette.isDark}",
            )
        }
    }

    @Test
    fun `the brush is the accent fade's geometry over the neutral stops in each layout direction`() {
        LayoutDirection.entries.forEach { direction ->
            listOf(DarkPalette, LightPalette).forEach { palette ->
                assertEquals(
                    AccentFillBrush(listOf(palette.neutral1, palette.neutral2), direction),
                    neutralFillBrush(palette, direction),
                    "isDark=${palette.isDark} $direction",
                )
            }
        }
    }

    @Test
    fun `the right-to-left brush differs from the left-to-right one`() {
        assertNotEquals(
            neutralFillBrush(DarkPalette, LayoutDirection.Ltr),
            neutralFillBrush(DarkPalette, LayoutDirection.Rtl),
            "an RTL neutral brush must carry its direction so its line is mirrored",
        )
    }

    @Test
    fun `the neutral fade is not the accent fade`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            assertNotEquals(accentFillStops(palette), neutralFillStops(palette), "isDark=${palette.isDark}")
        }
    }
}
