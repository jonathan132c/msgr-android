package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MsgrColorsTest {
    // The canvas palette, verbatim from the ticket. A token drifting from the design must turn this red.
    private val expected =
        linkedMapOf(
            "background" to (MsgrColors.background to 0xFF0F1315),
            "surface" to (MsgrColors.surface to 0xFF171C1F),
            "surface2" to (MsgrColors.surface2 to 0xFF1F262A),
            "border" to (MsgrColors.border to 0xFF2A3338),
            "text" to (MsgrColors.text to 0xFFEEF1EC),
            "muted" to (MsgrColors.muted to 0xFF9BA7A6),
            "accent" to (MsgrColors.accent to 0xFFC8F169),
            "onAccent" to (MsgrColors.onAccent to 0xFF111A00),
            "warn" to (MsgrColors.warn to 0xFFFFB199),
            // The Username artboard's warning card (MSGR-3.9-ANDROID).
            "warnSurface" to (MsgrColors.warnSurface to 0xFF2A1A14),
        )

    @Test
    fun `the Conversation artboard's colors are tokens, byte for byte`() {
        // #2B3A1C tile, #2E3D0A meta on accent, rgba(17,26,0,0.12) quote block, #4A565B idle waveform.
        val conversation =
            mapOf(
                "avatarTile" to (MsgrColors.avatarTile to 0xFF2B3A1CL),
                "onAccentMuted" to (MsgrColors.onAccentMuted to 0xFF2E3D0AL),
                "quoteOnAccent" to (MsgrColors.quoteOnAccent to 0x1F111A00L),
                "waveformIdle" to (MsgrColors.waveformIdle to 0xFF4A565BL),
                // MSGR-5.4-ANDROID: the view-once viewer's full black backdrop.
                "viewerBackground" to (MsgrColors.viewerBackground to 0xFF000000L),
            )
        conversation.forEach { (name, pair) ->
            val actual = pair.first.toArgb().toLong() and 0xFFFFFFFFL
            assertEquals(pair.second, actual, "MsgrColors.$name is 0x${actual.toString(16).uppercase()}")
        }
    }

    @Test
    fun `all ten canvas colors are tokens`() {
        assertEquals(10, expected.size, "palette entries: ${expected.keys}")
    }

    @Test
    fun `every MsgrColors value equals its canvas hex byte for byte`() {
        expected.forEach { (name, pair) ->
            val (color, hex) = pair
            val actual = color.toArgb().toLong() and 0xFFFFFFFFL
            assertEquals(hex, actual, "MsgrColors.$name is 0x${actual.toString(16).uppercase()}")
        }
    }

    @Test
    fun `every MsgrColors value equals the Color built from its canvas hex`() {
        expected.forEach { (name, pair) ->
            val color: Color = pair.first
            assertEquals(Color(pair.second), color, "MsgrColors.$name is $color")
        }
    }
}
