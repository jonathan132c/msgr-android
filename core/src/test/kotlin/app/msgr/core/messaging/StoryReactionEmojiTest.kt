package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.stories.StoredStory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.5-ANDROID review round 4: a story reaction's emoji is an ALLOWLIST — one grapheme carrying an
 * Extended_Pictographic code point (or a keycap / regional-indicator flag), built only from emoji joiners and
 * modifiers — so a peer cannot put bidi controls, invisible characters, digits or a Zalgo blob into the app's own
 * "<Name> reacted … to your story" row.
 */
class StoryReactionEmojiTest {
    private fun codes(vararg points: Int) = String(points, 0, points.size)

    @Test
    fun `controls, invisibles, digits, marks, letters and text are refused`() {
        val zalgo = "!" + (0x0301..0x0320).joinToString("") { codes(it) }
        val longChain = List(9) { "👩" }.joinToString("‍") // 9 women + 8 ZWJ = 17 code points
        val invalid =
            mapOf(
                "RLO" to "‮",
                "ZWSP" to "​",
                "Arabic-Indic three" to "٣",
                "fullwidth one" to "１",
                "Zalgo" to zalgo,
                "sentence" to "nice story",
                "letter" to "a",
                "digit" to "1",
                "emoji + RLO" to "❤️‮",
                "17-point ZWJ chain" to longChain,
                "empty" to "",
                "lone ZWJ" to "‍",
                "lone VS16" to "️",
                "lone keycap" to "⃣",
            )
        for ((name, value) in invalid) {
            assertFalse(StoryReactionEmoji.isValid(value), "$name accepted: ${value.codePoints().toArray().toList()}")
        }
    }

    @Test
    fun `emoji, skin tones, ZWJ families, flags and keycaps are accepted`() {
        val valid =
            mapOf(
                "red heart" to "❤️",
                "thumbs up medium" to "👍🏽",
                "family" to "👨‍👩‍👧",
                "US flag" to "🇺🇸",
                "keycap one" to "1️⃣",
                "joy" to "😂",
                "fire" to "🔥",
                "England" to codes(0x1F3F4, 0xE0067, 0xE0062, 0xE0065, 0xE006E, 0xE0067, 0xE007F),
            )
        for ((name, value) in valid) {
            assertTrue(StoryReactionEmoji.isValid(value), "$name refused: ${value.codePoints().toArray().toList()}")
        }
    }

    @Test
    fun `a bidi-control reaction to the own story is dropped and stores nothing`() {
        val store = InMemoryMessageStore()
        val story = StoredStory(authorAci = ME, timestamp = STORY_AT, receivedAt = STORY_AT)
        val ownStory = { aci: String, at: Long -> story.takeIf { aci == it.authorAci && at == it.timestamp } }
        val inbound = StoryReactionInbound(store, ME, ownStory, null)
        val reaction = Content.Reaction(STORY_AT, ME, "‮", story = true, timestamp = STORY_AT + 1)

        val result = inbound.apply(MARA, reaction, now = STORY_AT + 2, guid = "guid-rlo")

        assertEquals(ReceiveResult.Dropped, result, "result: $result")
        assertEquals(emptyList<Any>(), store.allConversations(), "conversations: ${store.allConversations()}")
    }

    private companion object {
        const val ME = "11111111-1111-4111-8111-111111111111"
        const val MARA = "22222222-2222-4222-8222-222222222222"
        const val STORY_AT = 1_700_000_000_000L
    }
}
