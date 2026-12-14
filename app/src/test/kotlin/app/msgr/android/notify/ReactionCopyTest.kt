package app.msgr.android.notify

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-5.25-ANDROID: the emoji to verb table behind "<name> liked / disliked / loves / reacted to your message". */
class ReactionCopyTest {
    private fun assertVerb(
        expected: ReactionVerb,
        emoji: String?,
    ) {
        assertEquals(expected, ReactionCopy.verb(emoji), "verb for ${emoji?.map { it.code.toString(HEX) }}")
    }

    @Test
    fun `a thumbs up is liked, with or without a skin tone`() {
        assertVerb(ReactionVerb.Liked, THUMBS_UP)
        TONES.forEach { tone -> assertVerb(ReactionVerb.Liked, THUMBS_UP + tone) }
        assertVerb(ReactionVerb.Liked, THUMBS_UP + "️")
    }

    @Test
    fun `a thumbs down is disliked, with or without a skin tone`() {
        assertVerb(ReactionVerb.Disliked, THUMBS_DOWN)
        TONES.forEach { tone -> assertVerb(ReactionVerb.Disliked, THUMBS_DOWN + tone) }
    }

    @Test
    fun `the red heart is loves with and without the emoji variation selector`() {
        assertVerb(ReactionVerb.Loves, "❤")
        assertVerb(ReactionVerb.Loves, "❤️")
        assertVerb(ReactionVerb.Loves, "❤︎")
    }

    @Test
    fun `any other emoji, a blank or no emoji is reacted`() {
        listOf(
            "😂", // laughing
            "😮", // surprised
            "🔥", // fire
            "👏", // clapping, the instrumented tests' default
            "💚", // green heart
            "💔", // broken heart
            "😍", // heart eyes
            "❤️‍🔥", // heart on fire: a ZWJ sequence, not the red heart
            "👍👍", // two thumbs are not one
            "",
            " ",
            null,
        ).forEach { emoji -> assertVerb(ReactionVerb.Reacted, emoji) }
    }

    private companion object {
        const val HEX = 16
        const val THUMBS_UP = "👍"
        const val THUMBS_DOWN = "👎"

        // U+1F3FB..U+1F3FF, the five Fitzpatrick modifiers.
        val TONES = (0x1F3FB..0x1F3FF).map { String(Character.toChars(it)) }
    }
}
