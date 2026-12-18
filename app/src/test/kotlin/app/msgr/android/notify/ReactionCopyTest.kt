package app.msgr.android.notify

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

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

    @Test
    fun `the source spells its variation selectors as escapes, never as invisible literals`() {
        // Gradle runs :app unit tests with the module directory as the working directory.
        val source = File(SOURCE_PATH)
        assertTrue(source.isFile, "ReactionCopy.kt not found at ${source.absolutePath}")
        val invisible = source.readLines().flatMapIndexed { index, line ->
            line.codePoints().toArray()
                .filter { it in VARIATION_SELECTORS || it == ZERO_WIDTH_JOINER }
                .map { "line ${index + 1}: U+${it.toString(HEX).uppercase().padStart(HEX_DIGITS, '0')}" }
        }
        assertTrue(invisible.isEmpty(), "invisible code points in ReactionCopy.kt, spell them as escapes: $invisible")
    }

    private companion object {
        const val HEX = 16
        const val HEX_DIGITS = 4
        const val SOURCE_PATH = "src/main/kotlin/app/msgr/android/notify/ReactionCopy.kt"
        const val ZERO_WIDTH_JOINER = 0x200D
        const val THUMBS_UP = "👍"
        const val THUMBS_DOWN = "👎"

        // U+FE00..U+FE0F, the Variation Selectors block (incl. U+FE0E text and U+FE0F emoji presentation).
        val VARIATION_SELECTORS = 0xFE00..0xFE0F

        // U+1F3FB..U+1F3FF, the five Fitzpatrick modifiers.
        val TONES = (0x1F3FB..0x1F3FF).map { String(Character.toChars(it)) }
    }
}
