package app.msgr.core.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-3.22-ANDROID: the group copy of a sent message, in both producers' shapes — iOS's `sentSync` with a `groupId`
 * and no `destinationAci` (MSGR-6.19-IOS) and msgr-desktop's `groupSentSync` (MSGR-6.20-DESKTOP). A `groupId` that is
 * present but unsafe makes the whole document unreadable, never a 1:1 copy.
 */
class GroupSentSyncCodecTest {
    private val inner = """{"body":"see you at 7","kind":"text","timestamp":1800000780000,"v":1}"""

    private fun copyOf(
        kind: String,
        groupId: String = """"$GROUP"""",
        extra: String = "",
    ) = """{"content":$inner,$extra"groupId":$groupId,"kind":"$kind","timestamp":1800000780000,"v":1}"""

    private fun groupCopy(json: String): Content.GroupSentSync {
        val decoded = ContentCodec.decodeJson(json)
        return decoded as? Content.GroupSentSync ?: error("not a group sent sync: $decoded")
    }

    @Test
    fun `the iOS form reads as a group copy whose nested document is kept verbatim`() {
        val copy = groupCopy(copyOf("sentSync"))

        assertEquals(GROUP, copy.groupId, "groupId")
        assertEquals(1800000780000, copy.timestamp, "timestamp")
        val nested = ContentCodec.decodeJson(copy.content)
        assertEquals(Content.Text(1800000780000, "see you at 7"), nested, "the nested document")
    }

    @Test
    fun `the desktop form reads as the same group copy`() {
        val ios = groupCopy(copyOf("sentSync"))
        val desktop = groupCopy(copyOf("groupSentSync"))

        assertEquals(ios, desktop, "the two producers' copies")
    }

    @Test
    fun `a valid groupId wins over a destinationAci`() {
        val copy = groupCopy(copyOf("sentSync", extra = """"destinationAci":"$ACI","""))

        assertEquals(GROUP, copy.groupId, "the group the copy names")
    }

    @Test
    fun `a present but unsafe or missing part makes the whole document unreadable`() {
        val unreadable =
            listOf(
                copyOf("sentSync", groupId = """"a/b""""),
                copyOf("sentSync", groupId = "7"),
                """{"groupId":"$GROUP","kind":"sentSync","timestamp":1,"v":1}""",
                """{"content":"text","groupId":"$GROUP","kind":"groupSentSync","timestamp":1,"v":1}""",
                """{"content":$inner,"kind":"groupSentSync","timestamp":1,"v":1}""",
                """{"content":$inner,"groupId":"$GROUP","kind":"groupSentSync","v":1}""",
            )
        for (json in unreadable) {
            val decoded = ContentCodec.decodeJson(json)
            assertTrue(decoded is Content.Unsupported, "expected Unsupported for $json but was $decoded")
        }
    }

    @Test
    fun `a 1 to 1 sentSync is still read as one, and a group copy round trips as the iOS form`() {
        val json = """{"content":$inner,"destinationAci":"$ACI","kind":"sentSync","timestamp":1,"v":1}"""
        assertEquals(Content.SentSync(ACI, 1, inner), ContentCodec.decodeJson(json), "the 1:1 copy")

        val copy = Content.GroupSentSync(GROUP, 1800000780000, inner)
        val encoded = ContentCodec.encodeJson(copy)
        assertEquals(copy, ContentCodec.decodeJson(encoded), "encode then decode")
        assertTrue(!encoded.contains("destinationAci"), "the iOS form carries no destinationAci: $encoded")
    }

    private companion object {
        const val GROUP = "0f7a2b8e-6c1d-4f3a-9b2e-5d4c3b2a1f00"
        const val ACI = "6f1c2b9e-8d3a-4c57-9e21-0a4b5c6d7e8f"
    }
}
