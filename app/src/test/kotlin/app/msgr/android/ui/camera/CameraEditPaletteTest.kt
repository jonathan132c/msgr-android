package app.msgr.android.ui.camera

import androidx.compose.ui.graphics.Color
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.storiesInkBlue
import app.msgr.android.ui.theme.storiesInkPurple
import app.msgr.android.ui.theme.storiesTintGreen
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-31.22-ANDROID AC5: the pen palette's names map to the artboard's always-dark values, and widths grow. */
class CameraEditPaletteTest {
    @Test
    fun `each palette colour is the artboard's dark value`() {
        val expected =
            mapOf(
                PenColour.White to Color(0xFFFFFFFF),
                PenColour.InkBlue to Color(0xFF9BD3F5),
                PenColour.InkPurple to Color(0xFFD8B4F5),
                PenColour.Warn1 to Color(0xFFDE2D35),
                PenColour.TintGreen to Color(0xFF2B3A1C),
            )

        assertEquals(PenColour.entries.toSet(), expected.keys, "the palette is these five names")
        expected.forEach { (name, value) -> assertEquals(value, CameraSendDimens.pen(name), "$name") }
    }

    @Test
    fun `the ink pens follow the Stories ink tokens`() {
        val blue = CameraSendDimens.pen(PenColour.InkBlue)
        val purple = CameraSendDimens.pen(PenColour.InkPurple)

        assertEquals(DarkPalette.storiesInkBlue, blue, "the blue pen is the Stories ink blue")
        assertEquals(DarkPalette.storiesInkPurple, purple, "the purple pen is the Stories ink purple")
    }

    @Test
    fun `the green pen stays the artboard's tint green, not the neutral accent-soft token`() {
        // MSGR-11.259 declined this half: the design system's tint-green is accentSoft (#262E32 in dark), a grey that
        // would be announced "Green" and nearly vanish on a dark photo.
        val green = CameraSendDimens.pen(PenColour.TintGreen)

        assertEquals(Color(0xFF2B3A1C), green, "the pen's green")
        assertNotEquals(DarkPalette.storiesTintGreen, green, "not the Stories token")
    }

    @Test
    fun `the three pen widths are strictly increasing fractions of the short edge and their chip lines too`() {
        val fractions = PenWidth.entries.map { it.fraction }
        val lines = PenWidth.entries.map { CameraSendDimens.penLine(it).value }

        assertEquals(3, fractions.size, "three widths")
        assertTrue(fractions.zipWithNext().all { (a, b) -> a < b }, "fractions $fractions")
        assertTrue(lines.zipWithNext().all { (a, b) -> a < b }, "chip lines $lines")
        assertTrue(fractions.all { it in 0.001f..0.05f }, "each fraction is a thin line of the short edge: $fractions")
    }
}
