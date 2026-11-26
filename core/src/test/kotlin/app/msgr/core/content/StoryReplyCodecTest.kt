package app.msgr.core.content

import app.msgr.core.profile.ProfileKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * MSGR-23.5-ANDROID: `text.storyContext` and `reaction.story`. A document carrying either is written in iOS's
 * sorted-key form (its producer, MSGR-23.6-IOS); every other document keeps its MSGR-3.6 bytes, and a malformed story
 * field makes the document Unsupported as the shared contract says.
 */
class StoryReplyCodecTest {
    @Test
    fun `a story reply is written with sorted keys at every level, optional fields included`() {
        val key = checkNotNull(ProfileKey.of(ByteArray(32) { 0x44 }))
        val reply = Content.Text(T1, "Count me in", expireTimerSeconds = 60, profileKey = key, storyContext = CONTEXT)

        val json = ContentCodec.encodeJson(reply)

        val keys = Regex("\"([A-Za-z]+)\":").findAll(json).map { it.groupValues[1] }.toList()
        assertEquals(
            listOf(
                "body",
                "expireTimerSeconds",
                "kind",
                "profileKey",
                "storyContext",
                "authorAci",
                "timestamp",
                "timestamp",
                "v",
            ),
            keys,
            "key order of $json",
        )
        assertEquals(reply, ContentCodec.decode(ContentCodec.encode(reply)), "round trip")
    }

    @Test
    fun `a text or a message reaction without a story field keeps its table-order bytes`() {
        assertEquals(
            """{"v":1,"kind":"text","timestamp":$T1,"body":"hi"}""",
            ContentCodec.encodeJson(Content.Text(T1, "hi")),
            "plain text",
        )
        assertEquals(
            """{"v":1,"kind":"reaction","targetTimestamp":$T0,"targetAuthorAci":"$AUTHOR",""" +
                """"emoji":"x","remove":false}""",
            ContentCodec.encodeJson(Content.Reaction(T0, AUTHOR, "x", timestamp = T1)),
            "a message reaction writes neither story nor its own timestamp",
        )
    }

    @Test
    fun `an absent story flag reads false, and a message reaction from iOS keeps reading as one`() {
        val ios = """{"emoji":"x","kind":"reaction","remove":false,"targetAuthorAci":"$AUTHOR",""" +
            """"targetTimestamp":$T0,"timestamp":$T1,"v":1}"""

        val decoded = ContentCodec.decodeJson(ios) as Content.Reaction

        assertFalse(decoded.story, "story read as ${decoded.story}")
        assertEquals(Content.Reaction(T0, AUTHOR, "x"), decoded, "decoded as $decoded")
    }

    @Test
    fun `a malformed storyContext makes the text Unsupported`() {
        val bad =
            listOf(
                "\"x\"",
                "{\"timestamp\":$T0}",
                "{\"authorAci\":\"$AUTHOR\"}",
                "{\"authorAci\":\"not-a-uuid\",\"timestamp\":$T0}",
                "{\"authorAci\":\"00000000-0000-4000-8000-0000000000AB\",\"timestamp\":$T0}",
                "{\"authorAci\":\"$AUTHOR\",\"timestamp\":\"$T0\"}",
            )
        bad.forEach { context ->
            val json = """{"body":"hi","kind":"text","storyContext":$context,"timestamp":$T1,"v":1}"""
            assertEquals(Content.Unsupported("text"), ContentCodec.decodeJson(json), "storyContext $context")
        }
    }

    @Test
    fun `a mistyped story flag or story timestamp makes the reaction Unsupported`() {
        listOf("\"story\":\"true\",", "\"story\":1,", "\"story\":true,\"timestamp\":\"$T1\",").forEach { field ->
            val json = """{"emoji":"x","kind":"reaction","remove":false,$field""" +
                """"targetAuthorAci":"$AUTHOR","targetTimestamp":$T0,"v":1}"""
            assertEquals(Content.Unsupported("reaction"), ContentCodec.decodeJson(json), "field $field")
        }
    }

    @Test
    fun `toString says only whether a story is named`() {
        val text = Content.Text(T1, "Count me in", storyContext = CONTEXT).toString()
        val reaction = Content.Reaction(T0, AUTHOR, "❤", story = true, timestamp = T1).toString()

        assertFalse("Count" in text || AUTHOR in text, "text printed $text")
        assertFalse("❤" in reaction || AUTHOR in reaction, "reaction printed $reaction")
    }

    private companion object {
        const val T0 = 1_767_303_000_000L
        const val T1 = 1_767_312_000_000L
        const val AUTHOR = "00000000-0000-4000-8000-000000000011"
        val CONTEXT = StoryContext(AUTHOR, T0)
    }
}
