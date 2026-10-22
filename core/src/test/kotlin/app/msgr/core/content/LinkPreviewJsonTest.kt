package app.msgr.core.content

import app.msgr.core.profile.ProfileKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A text's optional `linkPreview` (MSGR-5.12-ANDROID): its byte form and the drop-never-Unsupported rule. */
class LinkPreviewJsonTest {
    private fun decodeText(json: String): Content.Text {
        val decoded = ContentCodec.decodeJson(json)
        assertTrue(decoded is Content.Text, "decoded as $decoded")
        return decoded as Content.Text
    }

    private fun withPreview(preview: String): String {
        val head = """{"v":1,"kind":"text","timestamp":$T0,"body":"see $URL""""
        return """$head,"linkPreview":$preview}"""
    }

    @Test
    fun `a text without a preview writes no linkPreview key at all`() {
        val json = ContentCodec.encodeJson(Content.Text(T0, "see $URL"))

        assertFalse("linkPreview" in json, "omit, never null: $json")
    }

    @Test
    fun `absent optional preview fields are omitted and the rest keep their order`() {
        val text = Content.Text(T0, "see $URL", linkPreview = LinkPreview(URL, description = "d"))

        val json = ContentCodec.encodeJson(text)

        assertTrue(json.endsWith(""","linkPreview":{"url":"$URL","description":"d"}}"""), "encoded as $json")
    }

    @Test
    fun `linkPreview comes after mentions and before profileKey`() {
        val key = checkNotNull(ProfileKey.of(ByteArray(32) { 0x44.toByte() }))
        val json =
            ContentCodec.encodeJson(
                Content.Text(T0, "see $URL", mentions = listOf(ACI), profileKey = key, linkPreview = LinkPreview(URL)),
            )

        val mentions = json.indexOf("\"mentions\"")
        val preview = json.indexOf("\"linkPreview\"")
        val profile = json.indexOf("\"profileKey\"")
        assertTrue(mentions in 0 until preview && preview < profile, "field order in $json")
    }

    @Test
    fun `a valid preview with unknown keys inside reads with the unknown keys ignored`() {
        val text = decodeText(withPreview("""{"url":"$URL","title":"T","favicon":"x","rank":3}"""))

        assertEquals(LinkPreview(URL, title = "T"), text.linkPreview, "preview read as ${text.linkPreview}")
    }

    @Test
    fun `every malformed preview is dropped and the text still reads`() {
        val malformed =
            listOf(
                "\"$URL\"",
                "[]",
                "{}",
                """{"url":7}""",
                """{"url":"http://example.org"}""",
                """{"url":"ftp://example.org"}""",
                """{"url":"https://${"a".repeat(LinkPreview.MAX_URL_CHARS)}"}""",
                """{"url":"$URL","title":7}""",
                """{"url":"$URL","title":null}""",
                """{"url":"$URL","description":false}""",
                """{"url":"$URL","title":"${"t".repeat(LinkPreview.MAX_TITLE_CHARS + 1)}"}""",
                """{"url":"$URL","description":"${"d".repeat(LinkPreview.MAX_DESCRIPTION_CHARS + 1)}"}""",
                """{"url":"$URL","image":"x"}""",
                """{"url":"$URL","image":${pointer(key = "not base64")}}""",
                """{"url":"$URL","image":${pointer(contentType = "application/pdf")}}""",
                """{"url":"$URL","image":${pointer(viewOnce = true)}}""",
                """{"url":"$URL","image":${pointer(size = LinkPreview.MAX_IMAGE_BYTES + 1)}}""",
            )

        malformed.forEach { preview ->
            val text = decodeText(withPreview(preview))

            assertEquals(null, text.linkPreview, "kept a malformed preview $preview")
            assertEquals("see $URL", text.body, "the body did not survive $preview")
        }
    }

    @Test
    fun `the limits themselves are accepted`() {
        val title = "t".repeat(LinkPreview.MAX_TITLE_CHARS)
        val description = "d".repeat(LinkPreview.MAX_DESCRIPTION_CHARS)
        val text =
            decodeText(
                withPreview(
                    """{"url":"$URL","title":"$title","description":"$description",""" +
                        """"image":${pointer(size = LinkPreview.MAX_IMAGE_BYTES)}}""",
                ),
            )

        assertEquals(title, text.linkPreview?.title, "title at the limit")
        assertEquals(description, text.linkPreview?.description, "description at the limit")
        assertEquals(LinkPreview.MAX_IMAGE_BYTES, text.linkPreview?.image?.size, "image at the limit")
    }

    @Test
    fun `an uppercase https scheme is https`() {
        val upper = "HTTPS://example.org"
        val document = """{"v":1,"kind":"text","timestamp":$T0,"body":"$upper","linkPreview":{"url":"$upper"}}"""

        val text = decodeText(document)

        assertEquals(upper, text.linkPreview?.url, "preview read as ${text.linkPreview}")
    }

    @Test
    fun `toString names presence only, never the url, title or description`() {
        val preview = LinkPreview(URL, "secret title", "secret description")

        val printed = "$preview ${Content.Text(T0, "body", linkPreview = preview)}"

        listOf("example", "secret").forEach { assertFalse(it in printed, "printed '$it': $printed") }
    }

    private fun pointer(
        key: String = "ERERERERERERERERERERERERERERERERERERERERERE=",
        contentType: String = "image/jpeg",
        viewOnce: Boolean = false,
        size: Long = 1_024,
    ): String = """{"attachmentId":"thumb-1","key":"$key","nonce":"IiIiIiIiIiIiIiIi",""" +
        """"digest":"MzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzMzM=","size":$size,""" +
        """"contentType":"$contentType","viewOnce":$viewOnce}"""

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val URL = "https://example.org/a"
        const val ACI = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
