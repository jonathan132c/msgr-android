package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-27.9-ANDROID: the warn family's tokens (design/msgr/Main.dc.html), the shared warn fade's stops, Material's
 * error/onError mapping and the AC2 contrast matrix, pure so no emulator. The fade's 135deg, RTL-mirrored geometry is
 * AccentFill.kt's [accentFillOffsets], pinned by AccentFillTest.
 */
class WarnFillTest {
    @Test
    fun `every warn family token equals its design system hex in both themes`() {
        val spec =
            linkedMapOf(
                "dark warn" to (DarkPalette.warn to 0xFFFF6B6BL),
                "dark onWarn" to (DarkPalette.onWarn to 0xFFFFFFFFL),
                "dark warnSoft" to (DarkPalette.warnSoft to 0xFF3A1A1CL),
                "dark warnTint" to (DarkPalette.warnTint to 0xFF2A1517L),
                "dark warn1" to (DarkPalette.warn1 to 0xFFDE2D35L),
                "dark warn2" to (DarkPalette.warn2 to 0xFFB01820L),
                "light warn" to (LightPalette.warn to 0xFFC81E28L),
                "light onWarn" to (LightPalette.onWarn to 0xFFFFFFFFL),
                "light warnSoft" to (LightPalette.warnSoft to 0xFFFDE3E4L),
                "light warnTint" to (LightPalette.warnTint to 0xFFFDECECL),
                "light warn1" to (LightPalette.warn1 to 0xFFDE2D35L),
                "light warn2" to (LightPalette.warn2 to 0xFFB01820L),
            )
        spec.forEach { (name, pair) ->
            val actual = pair.first.toArgb().toLong() and 0xFFFFFFFFL
            assertEquals(pair.second, actual, "$name is 0x${actual.toString(16).uppercase()}")
        }
    }

    @Test
    fun `the warning card and destructive surfaces are the warn tints in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            assertEquals(palette.warnTint, palette.warnSurface, "$name warnSurface")
            assertEquals(palette.warnSoft, palette.destructiveSurface, "$name destructiveSurface")
        }
    }

    @Test
    fun `the fade runs from warn1 to warn2, the same in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            assertEquals(listOf(palette.warn1, palette.warn2), warnFillStops(palette), "isDark=${palette.isDark}")
        }
        assertEquals(warnFillStops(DarkPalette), warnFillStops(LightPalette), "dark vs light stops")
    }

    @Test
    fun `the Material scheme's error is warn and onError is onWarn in both themes`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            val scheme = materialColorScheme(palette)
            assertEquals(palette.warn, scheme.error, "$name error is ${scheme.error}")
            assertEquals(palette.onWarn, scheme.onError, "$name onError is ${scheme.onError}")
        }
    }

    /** AC2: white on both fade stops, and the flat warn on the theme background, reach 4.5:1 in both themes. */
    @Test
    fun `white on both fade stops and flat warn on the background reach 4 point 5 to 1`() {
        listOf(DarkPalette, LightPalette).forEach { palette ->
            val name = if (palette.isDark) "dark" else "light"
            val pairs =
                mapOf(
                    "white on warn1" to (Color.White to palette.warn1),
                    "white on warn2" to (Color.White to palette.warn2),
                    "onWarn on warn1" to (palette.onWarn to palette.warn1),
                    "onWarn on warn2" to (palette.onWarn to palette.warn2),
                    "warn on background" to (palette.warn to palette.background),
                    "warn on surface" to (palette.warn to palette.surface),
                    "warn on warnSurface" to (palette.warn to palette.warnSurface),
                    "warn on destructiveSurface" to (palette.warn to palette.destructiveSurface),
                )
            pairs.forEach { (pairName, pair) ->
                val ratio = contrast(pair.first, pair.second)
                assertTrue(ratio >= TEXT_CONTRAST, "$name $pairName is $ratio:1")
            }
        }
    }

    /** AC2's failure boundary: the old dark coral under white fails, so the matrix above is live. */
    @Test
    fun `white on the old dark warn fails`() {
        val ratio = contrast(Color.White, Color(OLD_DARK_WARN))
        assertTrue(ratio < TEXT_CONTRAST, "white on the old dark warn is $ratio:1")
    }

    /** WCAG 2.x contrast ratio from sRGB relative luminance (MsgrColorsTest's formula). */
    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val (dark, light) = listOf(luminance(a), luminance(b)).sorted()
        return (light + LUMINANCE_FLARE) / (dark + LUMINANCE_FLARE)
    }

    private fun luminance(color: Color): Double {
        fun channel(c: Float): Double = if (c <= 0.04045f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private companion object {
        const val LUMINANCE_FLARE = 0.05
        const val TEXT_CONTRAST = 4.5

        /** The dark warn before MSGR-27.9-ANDROID. */
        const val OLD_DARK_WARN = 0xFFFFB199
    }
}
