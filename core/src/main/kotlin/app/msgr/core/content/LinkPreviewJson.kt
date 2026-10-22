package app.msgr.core.content

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A `text` document's optional `linkPreview` object (MSGR-5.12-ANDROID; docs/content-schema.md): `url`, then the
 * optional `title`, `description` and `image` (an attachment pointer in [AttachmentJson]'s field order), absent fields
 * omitted. Kept apart from [ContentCodec] only to keep that file readable; the canonical-form rules are the codec's.
 *
 * Reading follows the `profileKey` / `mentions` convention: a preview that is not exactly this shape — url missing,
 * not https or too long, a mistyped or over-long optional field, an unreadable image pointer, an image that is not a
 * non-view-once `image/` pointer of at most [LinkPreview.MAX_IMAGE_BYTES] — is DROPPED as a whole and the text still
 * reads; it never makes the document Unsupported. Unknown keys inside the object are ignored.
 */
// detekt ReturnCount: a guard-clause parser — each refused field drops the preview.
@Suppress("ReturnCount")
internal object LinkPreviewJson {
    /** The document key the preview travels under, after `mentions` and before `profileKey`. */
    const val KEY = "linkPreview"

    fun write(preview: LinkPreview): JsonObject = buildJsonObject {
        put("url", preview.url)
        preview.title?.let { put("title", it) }
        preview.description?.let { put("description", it) }
        preview.image?.let { put("image", AttachmentJson.writePointer(it)) }
    }

    /** The preview in [element], or null when it is absent or not a valid preview (then it is dropped). */
    fun read(element: JsonElement?): LinkPreview? {
        val preview = element as? JsonObject ?: return null
        val url = preview.string("url")?.takeIf(::isValidUrl) ?: return null
        val title = optionalText(preview, "title", LinkPreview.MAX_TITLE_CHARS) ?: return null
        val description = optionalText(preview, "description", LinkPreview.MAX_DESCRIPTION_CHARS) ?: return null
        val image =
            when (val value = preview["image"]) {
                null -> null
                is JsonObject -> AttachmentJson.readPointer(value)?.takeIf(::isValidImage) ?: return null
                else -> return null
            }
        return LinkPreview(url, title.value, description.value, image)
    }

    /** True for an https url of at most [LinkPreview.MAX_URL_CHARS] chars. */
    fun isValidUrl(url: String): Boolean = url.length <= LinkPreview.MAX_URL_CHARS && LinkPreview.isHttps(url)

    /** A thumbnail is one ordinary (never view-once) image no larger than [LinkPreview.MAX_IMAGE_BYTES]. */
    fun isValidImage(pointer: AttachmentPointer): Boolean {
        val fits = pointer.size <= LinkPreview.MAX_IMAGE_BYTES
        return pointer.isImage && !pointer.viewOnce && fits
    }

    /** An optional field's outcome: absent ([value] null) or a valid string; null overall when present but invalid. */
    private class Optional(
        val value: String?,
    )

    private fun optionalText(
        preview: JsonObject,
        name: String,
        maxChars: Int,
    ): Optional? {
        if (name !in preview) return Optional(null)
        val text = preview.string(name)?.takeIf { it.length <= maxChars } ?: return null
        return Optional(text)
    }

    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeIf { it.isString }?.content
    }
}
