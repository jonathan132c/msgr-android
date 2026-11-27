package app.msgr.android.ui.theme

import androidx.compose.ui.unit.sp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-5.23-ANDROID: the reaction picker's emoji style is exactly 1.5x the [MsgrTypography.body] it rendered at
 * before, in the same face, so a drift of either token goes red without an emulator.
 */
class ReactionEmojiTypeTest {
    private val emoji = MsgrTypography.reactionEmoji
    private val previous = MsgrTypography.body

    @Test
    fun `the reaction emoji are 22,5sp, one and a half times the previous 15sp body`() {
        assertEquals(15.sp, previous.fontSize, "the previous emoji size (body) was ${previous.fontSize}")
        assertEquals(22.5.sp, emoji.fontSize, "reactionEmoji is ${emoji.fontSize}")
        assertEquals(1.5f, emoji.fontSize.value / previous.fontSize.value, "ratio of ${emoji.fontSize} to body")
    }

    @Test
    fun `only the size changes, so the glyph box grows in proportion`() {
        assertEquals(previous.fontFamily, emoji.fontFamily, "font family")
        assertEquals(previous.fontWeight, emoji.fontWeight, "font weight ${emoji.fontWeight}")
        // body leaves the line height to the font's metrics, which scale with the size; so does reactionEmoji.
        assertEquals(previous.lineHeight, emoji.lineHeight, "line height ${emoji.lineHeight}")
        assertEquals(previous.copy(fontSize = emoji.fontSize), emoji, "reactionEmoji differs from body beyond its size")
    }
}
