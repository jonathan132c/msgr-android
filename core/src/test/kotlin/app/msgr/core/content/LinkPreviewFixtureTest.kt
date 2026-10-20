package app.msgr.core.content

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * docs/link-preview-fixture.json is the paired-platform fixture (MSGR-5.12-ANDROID; MSGR-5.13-IOS commits the same
 * bytes): this reads THAT file — its path is passed by core/build.gradle.kts — and decodes every case with the real
 * codec, so the two clients agree on which optional linkPreview fields a document carries, which are dropped, and the
 * exact canonical bytes.
 */
class LinkPreviewFixtureTest {
    private val cases: List<JsonObject> by lazy {
        val path = checkNotNull(System.getProperty("msgr.linkPreviewFixture")) { "msgr.linkPreviewFixture is not set" }
        Json.parseToJsonElement(File(path).readText(Charsets.UTF_8)).jsonObject.getValue("cases").jsonArray.map {
            it.jsonObject
        }
    }

    @Test
    fun `the fixture covers every optional-field combination and every drop rule`() {
        val names = cases.map { it.string("name") }

        assertEquals(
            listOf(
                "full",
                "title-only",
                "description-only",
                "url-only-before-profile-key",
                "no-preview",
                "unknown-keys-ignored",
                "not-https-dropped",
                "mistyped-title-dropped",
                "bad-image-pointer-dropped",
                "not-an-object-dropped",
            ),
            names,
            "fixture cases",
        )
    }

    @Test
    fun `every case decodes to a readable text with exactly the expected linkPreview fields`() {
        cases.forEach { case ->
            val name = case.string("name")
            val decoded = ContentCodec.decodeJson(case.string("document"))

            assertTrue(decoded is Content.Text, "$name decoded as $decoded")
            val preview = (decoded as Content.Text).linkPreview
            val expect = case["expect"]
            if (expect == null || expect is JsonNull) {
                assertEquals(null, preview, "$name kept a preview")
            } else {
                assertPreview(name, expect.jsonObject, preview)
            }
        }
    }

    @Test
    fun `every canonical case re-encodes to exactly its fixture bytes`() {
        cases.filter { it.getValue("canonical").jsonPrimitive.boolean }.forEach { case ->
            val document = case.string("document")

            val encoded = ContentCodec.encodeJson(ContentCodec.decodeJson(document))

            assertEquals(document, encoded, "${case.string("name")} re-encoded as $encoded")
        }
    }

    private fun assertPreview(
        name: String,
        expect: JsonObject,
        preview: LinkPreview?,
    ) {
        checkNotNull(preview) { "$name dropped its preview" }
        assertEquals(expect.string("url"), preview.url, "$name url")
        assertEquals(expect.optString("title"), preview.title, "$name title")
        assertEquals(expect.optString("description"), preview.description, "$name description")
        val image = expect["image"]?.jsonObject
        if (image == null) {
            assertEquals(null, preview.image, "$name image")
            return
        }
        val pointer = checkNotNull(preview.image) { "$name lost its image" }
        assertEquals(image.string("attachmentId"), pointer.attachmentId, "$name image id")
        assertEquals(image.getValue("size").jsonPrimitive.long, pointer.size, "$name image size")
        assertEquals(image.string("contentType"), pointer.contentType, "$name image type")
        assertEquals(image.getValue("width").jsonPrimitive.int, pointer.width, "$name image width")
        assertEquals(image.getValue("height").jsonPrimitive.int, pointer.height, "$name image height")
    }

    private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.optString(key: String): String? = this[key]?.jsonPrimitive?.content
}
