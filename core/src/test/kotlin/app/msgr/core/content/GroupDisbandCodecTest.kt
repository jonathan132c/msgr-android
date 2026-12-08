package app.msgr.core.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * MSGR-33.13-ANDROID: the `groupDisband` kind of docs/content-schema.md. The contract's exact vector decodes as a
 * groupDisband for its group; the codec writes the sorted-key form, reads any key order, and refuses — as Unsupported,
 * never a half-read document — a missing or mistyped field or a groupId that is not one safe path segment (it becomes
 * GET /groups/{id}).
 */
class GroupDisbandCodecTest {
    @Test
    fun `the contract vector decodes as a groupDisband for group 00000000-0000-4000-8000-0000000000aa`() {
        val decoded = ContentCodec.decode(ContentCodec.pad(VECTOR.toByteArray(Charsets.UTF_8)))

        assertEquals(Content.GroupDisband(GROUP, 1_800_000_000_000), decoded, "the vector decoded as $decoded")
        assertEquals(GROUP, (decoded as Content.GroupDisband).groupId, "the disbanded group")
    }

    @Test
    fun `a groupDisband is written in sorted-key form and read in any key order`() {
        val document = Content.GroupDisband(GROUP, 1_800_000_000_000)

        assertEquals(VECTOR, ContentCodec.encodeJson(document), "the encoded groupDisband")
        val codecOrder = """{"v":1,"kind":"groupDisband","groupId":"$GROUP","timestamp":1800000000000}"""
        assertEquals(document, ContentCodec.decodeJson(codecOrder), "the v-first key order")
    }

    @Test
    fun `a groupDisband with a missing or mistyped field or an unsafe groupId reads as Unsupported`() {
        listOf(
            """{"groupId":"$GROUP","kind":"groupDisband","v":1}""",
            """{"kind":"groupDisband","timestamp":1800000000000,"v":1}""",
            """{"groupId":"$GROUP","kind":"groupDisband","timestamp":"1800000000000","v":1}""",
            """{"groupId":7,"kind":"groupDisband","timestamp":1800000000000,"v":1}""",
            """{"groupId":"../accounts","kind":"groupDisband","timestamp":1800000000000,"v":1}""",
            """{"groupId":"a/b","kind":"groupDisband","timestamp":1800000000000,"v":1}""",
            """{"groupId":"","kind":"groupDisband","timestamp":1800000000000,"v":1}""",
            """{"groupId":"$GROUP","kind":"groupDisband","timestamp":1800000000000,"v":2}""",
        ).forEach { document ->
            assertEquals(Content.Unsupported("groupDisband"), ContentCodec.decodeJson(document), document)
        }
    }

    @Test
    fun `an unsafe groupId cannot be encoded and toString never prints the id`() {
        assertThrows<IllegalArgumentException> { ContentCodec.encodeJson(Content.GroupDisband("a/b", 1)) }
        val printed = Content.GroupDisband(GROUP, 1_800_000_000_000).toString()
        assertFalse(GROUP in printed, "toString printed the group id: $printed")
        assertTrue("1800000000000" in printed, "toString: $printed")
    }

    private companion object {
        const val GROUP = "00000000-0000-4000-8000-0000000000aa"
        const val VECTOR =
            """{"groupId":"00000000-0000-4000-8000-0000000000aa",""" +
                """"kind":"groupDisband","timestamp":1800000000000,"v":1}"""
    }
}
