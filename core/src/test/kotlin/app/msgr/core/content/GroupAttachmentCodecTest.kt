package app.msgr.core.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.14-ANDROID: the `attachment` kind's optional `groupId` and caption `body` (MSGR-6.12-IOS's contract). Present,
 * `groupId` must be one safe id string and `body` a string — anything else makes the whole document Unsupported, never
 * silently re-read as a 1:1 attachment. A group attachment is written in iOS's sorted-key form; a 1:1 one keeps its
 * bytes.
 */
class GroupAttachmentCodecTest {
    private val pointer =
        AttachmentPointer(
            attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
            key = ByteArray(32) { 0x11 },
            nonce = ByteArray(12) { 0x22 },
            digest = ByteArray(32) { 0x33 },
            size = 48_213,
            contentType = "image/jpeg",
        )

    @Test
    fun `a groupId that is not one safe id string makes the attachment Unsupported`() {
        listOf("\"../groups\"", "\"\"", "42", "null", "[\"$GROUP\"]").forEach { groupId ->
            val json = """{"v":1,"kind":"attachment","timestamp":$T0,"attachments":[$POINTER],"groupId":$groupId}"""

            val decoded = ContentCodec.decodeJson(json)

            assertEquals(Content.Unsupported("attachment"), decoded, "groupId $groupId decoded as $decoded")
        }
    }

    @Test
    fun `a caption that is not a string makes the attachment Unsupported`() {
        listOf("42", "null", "{}").forEach { body ->
            val json = """{"v":1,"kind":"attachment","timestamp":$T0,"attachments":[$POINTER],"body":$body}"""

            val decoded = ContentCodec.decodeJson(json)

            assertEquals(Content.Unsupported("attachment"), decoded, "body $body decoded as $decoded")
        }
    }

    @Test
    fun `a group attachment round-trips with groupId sorted between expireTimerSeconds and kind`() {
        val content = Content.Attachment(T0, listOf(pointer), expireTimerSeconds = 3_600, groupId = GROUP)

        val json = ContentCodec.encodeJson(content)

        val keys = listOf("\"attachments\":", "\"expireTimerSeconds\":", "\"groupId\":", "\"kind\":", "\"timestamp\":")
        val at = keys.map { json.indexOf(it) }
        assertTrue(at.all { it >= 0 } && at == at.sorted(), "top-level key order in $json")
        assertTrue(json.endsWith(",\"v\":1}"), "v is not last in $json")
        assertTrue(json.contains("{\"attachmentId\":\"${pointer.attachmentId}\",\"contentType\":"), "pointer: $json")
        assertEquals(content, ContentCodec.decode(ContentCodec.encode(content)), "round trip of $json")
    }

    @Test
    fun `a 1 to 1 attachment keeps its spec-order bytes`() {
        val json = ContentCodec.encodeJson(Content.Attachment(T0, listOf(pointer)))

        assertTrue(json.startsWith("{\"v\":1,\"kind\":\"attachment\",\"timestamp\":$T0,"), "1:1 bytes: $json")
        assertTrue("groupId" !in json && "body" !in json, "1:1 bytes: $json")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val GROUP = "0f7a2b8e-6c1d-4f3a-9b2e-5d4c3b2a1f00"
        const val POINTER =
            """{"attachmentId":"5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",""" +
                """"key":"ERERERERERERERERERERERERERERERERERERERERERE=",""" +
                """"nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":48213,""" +
                """"contentType":"image/jpeg","viewOnce":false}"""
    }
}
