package app.msgr.android.ui.camera

import androidx.compose.ui.graphics.Color
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `the three pen widths are strictly increasing fractions of the short edge and their chip lines too`() {
        val fractions = PenWidth.entries.map { it.fraction }
        val lines = PenWidth.entries.map { CameraSendDimens.penLine(it).value }

        assertEquals(3, fractions.size, "three widths")
        assertTrue(fractions.zipWithNext().all { (a, b) -> a < b }, "fractions $fractions")
        assertTrue(lines.zipWithNext().all { (a, b) -> a < b }, "chip lines $lines")
        assertTrue(fractions.all { it in 0.001f..0.05f }, "each fraction is a thin line of the short edge: $fractions")
    }
}
