package app.msgr.android.ui.theme

import androidx.compose.ui.unit.sp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-5.21-ANDROID: a one- or two-emoji message renders at exactly twice the [MsgrTypography.body] a text message
 * uses, in the same face, so a drift of either token goes red without an emulator.
 */
class EmojiBodyTypeTest {
    private val emoji = MsgrTypography.emojiLarge
    private val regular = MsgrTypography.body

    @Test
    fun `large emoji are 30sp, twice the regular 15sp message text`() {
        assertEquals(15.sp, regular.fontSize, "the regular message text (body) is ${regular.fontSize}")
        assertEquals(30.sp, emoji.fontSize, "emojiLarge is ${emoji.fontSize}")
        assertEquals(2f, emoji.fontSize.value / regular.fontSize.value, "ratio of ${emoji.fontSize} to body")
    }

    @Test
    fun `only the size differs from the regular message text`() {
        assertEquals(regular.lineHeight, emoji.lineHeight, "line height ${emoji.lineHeight}")
        assertEquals(regular.copy(fontSize = emoji.fontSize), emoji, "emojiLarge differs from body beyond its size")
    }
}
