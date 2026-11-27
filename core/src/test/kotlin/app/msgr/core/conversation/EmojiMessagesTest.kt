package app.msgr.core.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-5.21-ANDROID: which text bodies are emoji only and how many emoji they hold, counted as grapheme clusters, so
 * a ZWJ family or a skin-tone variant is one emoji and any other non-whitespace character makes the message regular.
 */
class EmojiMessagesTest {
    private companion object {
        /** man, ZWJ, woman, ZWJ, girl, ZWJ, boy: seven code points, one emoji. */
        const val FAMILY = "👨‍👩‍👧‍👦"

        /** thumbs up + medium skin tone: two code points, one emoji. */
        const val THUMBS_SKIN = "👍🏽"

        /** heavy black heart + VS16. */
        const val HEART = "❤️"

        /** regional indicators J + P. */
        const val FLAG = "🇯🇵"

        /** digit one + VS16 + combining enclosing keycap. */
        const val KEYCAP = "1️⃣"

        const val SMILE = "🙂"
    }

    @Test
    fun `a ZWJ family sequence counts as one emoji`() {
        val count = EmojiMessages.emojiCount(FAMILY)
        assertEquals(1, count, "family of ${FAMILY.codePointCount(0, FAMILY.length)} code points counted $count")
        assertTrue(EmojiMessages.isLarge(FAMILY), "a lone family emoji is large")
    }

    @Test
    fun `a skin-tone variant counts as one emoji`() {
        val count = EmojiMessages.emojiCount(THUMBS_SKIN)
        assertEquals(1, count, "skin-tone thumbs up counted $count")
        assertEquals(2, EmojiMessages.emojiCount(THUMBS_SKIN + FAMILY), "skin tone + family")
        assertTrue(EmojiMessages.isLarge(THUMBS_SKIN + FAMILY), "two emoji are large")
    }

    @Test
    fun `VS16, flag and keycap sequences each count as one emoji`() {
        for (emoji in listOf(HEART, FLAG, KEYCAP)) {
            val count = EmojiMessages.emojiCount(emoji)
            assertEquals(1, count, "${emoji.codePoints().toArray().joinToString { "%X".format(it) }} counted $count")
        }
    }

    @Test
    fun `whitespace between and around emoji is allowed`() {
        assertEquals(2, EmojiMessages.emojiCount("$SMILE $SMILE"), "interior space")
        assertEquals(2, EmojiMessages.emojiCount(" $SMILE\n$HEART  "), "leading, newline and trailing whitespace")
        assertTrue(EmojiMessages.isLarge("$SMILE $SMILE"), "two spaced emoji are large")
    }

    @Test
    fun `three or more emoji are counted but not large`() {
        val three = SMILE + HEART + FAMILY
        assertEquals(3, EmojiMessages.emojiCount(three), "three emoji")
        assertFalse(EmojiMessages.isLarge(three), "three emoji stay regular")
        assertFalse(EmojiMessages.isLarge(SMILE.repeat(10)), "ten emoji stay regular")
    }

    @Test
    fun `any non-emoji non-whitespace character makes the message regular`() {
        for (body in listOf("${SMILE}a", "hi $SMILE", "${SMILE}1", "1", "#", "$SMILE!", "ok", "$SMILE $SMILE x")) {
            assertNull(EmojiMessages.emojiCount(body), "'$body' counted ${EmojiMessages.emojiCount(body)}")
            assertFalse(EmojiMessages.isLarge(body), "'$body' is large")
        }
    }

    @Test
    fun `an empty, blank or missing body is regular`() {
        for (body in listOf(null, "", " ", "\n\t ")) {
            assertNull(EmojiMessages.emojiCount(body), "'$body' counted ${EmojiMessages.emojiCount(body)}")
            assertFalse(EmojiMessages.isLarge(body), "'$body' is large")
        }
    }
}
