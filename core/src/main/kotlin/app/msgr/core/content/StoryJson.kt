package app.msgr.core.content

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The `story` kind's fields (MSGR-23.2-ANDROID; docs/content-schema.md, the spec's "Content document" table): after
 * `v` and `kind`, in exactly this order — `timestamp`, then EXACTLY ONE of `text: {body, background, font}` or
 * `attachment: {…}` (one pointer, shaped like an `attachment` kind's list entry), then optional `caption`, optional
 * `link: {url}` and optional `groupId`. Kept apart from [ContentCodec] only to keep that file readable.
 *
 * Reading is strict: a document carrying both `text` and `attachment` (or neither), a `background` outside the six
 * colours, a `font` outside display/body/mono, a `link.url` that is not https, an unsafe `groupId`, or any present
 * field of the wrong type is unreadable as a whole — the codec's Unsupported — and a receiver stores nothing for it.
 */
// detekt ReturnCount: a guard-clause parser — each missing, mistyped or out-of-rule field returns null (Unsupported).
@Suppress("ReturnCount")
object StoryJson {
    private const val TIMESTAMP = "timestamp"
    private const val TEXT = "text"
    private const val ATTACHMENT = "attachment"
    private const val CAPTION = "caption"
    private const val LINK = "link"
    private const val GROUP_ID = "groupId"

    /** [story]'s fields after `v` and `kind`. */
    internal fun JsonObjectBuilder.putStory(story: Content.Story) {
        put(TIMESTAMP, story.timestamp)
        story.text?.let { text ->
            putJsonObject(TEXT) {
                put("body", text.body)
                put("background", text.background)
                put("font", text.font.wire)
            }
        }
        story.attachment?.let { put(ATTACHMENT, AttachmentJson.writePointer(it)) }
        story.caption?.let { put(CAPTION, it) }
        story.linkUrl?.let { url ->
            require(LinkPreview.isHttps(url)) { "a story link is https only" }
            putJsonObject(LINK) { put("url", url) }
        }
        story.groupId?.let { put(GROUP_ID, it) }
    }

    /** The story, or null when the document breaks any rule in the class comment. */
    internal fun read(document: JsonObject): Content.Story? {
        val timestamp = (document[TIMESTAMP] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
        val face = readFace(document) ?: return null
        val caption = if (CAPTION in document) document.string(CAPTION) ?: return null else null
        val link = if (LINK in document) readLink(document[LINK] as? JsonObject ?: return null) ?: return null else null
        val groupId = if (GROUP_ID in document) readGroupId(document) ?: return null else null
        return Content.Story(timestamp, face.text, face.attachment, caption, link, groupId)
    }

    /** A story's one face. */
    private class Face(
        val text: StoryText?,
        val attachment: AttachmentPointer?,
    )

    /**
     * The document's face, or null when it has both `text` and `attachment`, neither (the spec's "exactly one of"
     * broken, so the whole document is refused), or the one it has does not read.
     */
    private fun readFace(document: JsonObject): Face? {
        val hasText = TEXT in document
        if (hasText == (ATTACHMENT in document)) return null
        return if (hasText) {
            (document[TEXT] as? JsonObject)?.let(::readText)?.let { Face(it, null) }
        } else {
            (document[ATTACHMENT] as? JsonObject)?.let(AttachmentJson::readPointer)?.let { Face(null, it) }
        }
    }

    private fun readGroupId(json: JsonObject): String? = json.string(GROUP_ID)?.takeIf(AttachmentPointer::isSafeId)

    /**
     * One attachment pointer as its canonical JSON object — how msgr.db's stories.attachment_json holds a story's
     * pointer (inside SQLCipher), byte for byte what the document carried.
     */
    fun pointerJson(pointer: AttachmentPointer): String = AttachmentJson.writePointer(pointer).toString()

    /** The pointer [json] holds, or null when it is not one ([pointerJson]'s inverse). */
    fun pointerFromJson(json: String): AttachmentPointer? {
        val element =
            try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
        return AttachmentJson.readPointer(element)
    }

    private fun readText(text: JsonObject): StoryText? {
        val body = text.string("body") ?: return null
        val background = text.string("background")?.takeIf { it in StoryText.BACKGROUNDS } ?: return null
        val font = StoryFont.entries.firstOrNull { it.wire == text.string("font") } ?: return null
        return StoryText(body, background, font)
    }

    private fun readLink(link: JsonObject): String? = link.string("url")?.takeIf(LinkPreview::isHttps)

    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeIf { it.isString }?.content
    }
}
