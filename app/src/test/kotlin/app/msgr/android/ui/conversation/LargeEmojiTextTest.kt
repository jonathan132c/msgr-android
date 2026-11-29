package app.msgr.android.ui.conversation

import app.msgr.core.conversation.EmojiMessages
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.197-ANDROID: the large emoji layout draws the emoji without the whitespace [EmojiMessages] skipped when it
 * counted them, while the count itself still reads the stored body.
 */
class LargeEmojiTextTest {
    @Test
    fun `leading, trailing and newline whitespace is not drawn`() {
        val body = " 😊\n❤️ "
        assertEquals(2, EmojiMessages.emojiCount(body), "the stored body still counts as two emoji")
        assertEquals("😊 ❤️", largeEmojiText(body), "drawn text for '$body'")
    }

    @Test
    fun `Kotlin whitespace between emoji collapses to one space`() {
        val body = "\u00A0😊\u001C\u00A0❤️\u001C"
        assertEquals(2, EmojiMessages.emojiCount(body), "the stored body still counts as two emoji")
        assertEquals("😊 ❤️", largeEmojiText(body))
    }

    @Test
    fun `a single space between emoji and a clean body are kept`() {
        assertEquals("😂 ❤️", largeEmojiText("😂 ❤️"))
        assertEquals("👍🏽❤️", largeEmojiText("👍🏽❤️"))
        assertEquals("😂", largeEmojiText("\t😂\r\n"))
        assertEquals("", largeEmojiText(null))
    }
}
