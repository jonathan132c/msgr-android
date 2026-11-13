package app.msgr.core.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * MSGR-23.2-ANDROID: the `story` kind's guard clauses ([StoryJson]) — every way a document can break the spec table
 * reads as Unsupported("story"), and a story can never be built, written or read with both faces.
 */
class StoryCodecTest {
    private fun decode(fields: String): Content = ContentCodec.decodeJson("""{"v":1,"kind":"story",$fields}""")

    @Test
    fun `a text story round-trips with its fields in the spec order`() {
        val story = Content.Story(T, text = TEXT, caption = "c", linkUrl = "https://a.example", groupId = "g-1")

        val json = ContentCodec.encodeJson(story)

        assertEquals(story, ContentCodec.decodeJson(json), "round trip of $json")
        val order = listOf("\"timestamp\"", "\"text\"", "\"caption\"", "\"link\"", "\"groupId\"").map(json::indexOf)
        assertEquals(order.sorted(), order, "field order in $json")
    }

    @Test
    fun `both faces, neither face and a mistyped face are refused`() {
        val text = """"text":{"body":"x","background":"#3E6B14","font":"body"}"""

        assertEquals(UNSUPPORTED, decode(""""timestamp":$T,$text,"attachment":$POINTER"""), "both")
        assertEquals(UNSUPPORTED, decode(""""timestamp":$T"""), "neither")
        assertEquals(UNSUPPORTED, decode(""""timestamp":$T,"text":"hello""""), "text as a string")
        assertEquals(UNSUPPORTED, decode(""""timestamp":$T,"attachment":[$POINTER]"""), "attachment as a list")
        assertTrue(decode(""""timestamp":$T,"attachment":$POINTER""") is Content.Story, "one pointer reads")
    }

    @Test
    fun `a background, font, link or groupId outside its rule is refused`() {
        fun text(
            background: String,
            font: String,
        ) = """"timestamp":$T,"text":{"body":"x","background":"$background","font":"$font"}"""

        StoryText.BACKGROUNDS.forEach { assertTrue(decode(text(it, "mono")) is Content.Story, "background $it") }
        assertEquals(UNSUPPORTED, decode(text("#3e6b14", "body")), "lowercase hex is not one of the six")
        assertEquals(UNSUPPORTED, decode(text("#000000", "body")), "an unlisted colour")
        assertEquals(UNSUPPORTED, decode(text("#3E6B14", "serif")), "an unlisted font")
        val ok = text("#3E6B14", "body")
        assertEquals(UNSUPPORTED, decode("""$ok,"link":{"url":"http://a.example"}"""), "http link")
        assertEquals(UNSUPPORTED, decode("""$ok,"link":"https://a.example""""), "link as a string")
        assertEquals(UNSUPPORTED, decode("""$ok,"caption":7"""), "caption as a number")
        assertEquals(UNSUPPORTED, decode("""$ok,"groupId":"a/b""""), "unsafe groupId")
        assertEquals(UNSUPPORTED, decode(ok.replace(""""timestamp":$T""", """"timestamp":"$T"""")), "string timestamp")
    }

    @Test
    fun `a story cannot be built with both faces, and toString carries no content`() {
        assertThrows<IllegalArgumentException> { Content.Story(T, text = TEXT, attachment = pointer()) }
        assertThrows<IllegalArgumentException> { Content.Story(T) }
        val story = Content.Story(T, text = TEXT, caption = "private caption", linkUrl = "https://a.example")
        val printed = story.toString()

        listOf("Rally", "private caption", "a.example").forEach { assertFalse(it in printed, "'$it' in $printed") }
    }

    @Test
    fun `the stored pointer json is the document's pointer and reads back`() {
        val json = StoryJson.pointerJson(pointer())

        assertEquals(POINTER, json, "pointer json")
        assertEquals(pointer(), StoryJson.pointerFromJson(json), "read back")
        assertEquals(null, StoryJson.pointerFromJson("not json"), "garbage")
    }

    private companion object {
        const val T = 1_767_225_600_000L
        val UNSUPPORTED = Content.Unsupported("story")
        val TEXT = StoryText("Rally", "#A8325E", StoryFont.Display)

        fun pointer() = AttachmentPointer(
            attachmentId = "a1",
            key = ByteArray(32) { 0x11 },
            nonce = ByteArray(12) { 0x22 },
            digest = ByteArray(32) { 0x33 },
            size = 10,
            contentType = "image/jpeg",
        )

        const val POINTER =
            """{"attachmentId":"a1","key":"ERERERERERERERERERERERERERERERERERERERERERE=",""" +
                """"nonce":"IiIiIiIiIiIiIiIi","digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=",""" +
                """"size":10,"contentType":"image/jpeg",""" +
                """"viewOnce":false}"""
    }
}
