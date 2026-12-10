package app.msgr.core.content

import app.msgr.core.attachments.AttachmentCipher
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Base64

/**
 * The `attachments` array of the `attachment` kind (MSGR-5.4-ANDROID; docs/content-schema.md): each pointer's fields
 * in the contract's order — attachmentId, key, nonce, digest, size, contentType, then the optional fileName and
 * duration, viewOnce, then the optional width and height — with key, nonce and digest as standard padded base64.
 * Kept apart from [ContentCodec] only to keep that file readable; the rules are the codec's.
 */
// detekt ReturnCount: a guard-clause parser — each missing, mistyped or mis-sized field returns null, which turns the
// whole document into Unsupported.
@Suppress("ReturnCount")
internal object AttachmentJson {
    fun write(pointers: List<AttachmentPointer>): JsonArray = buildJsonArray {
        pointers.forEach { pointer -> add(writePointer(pointer)) }
    }

    /** One pointer object; also a link preview's `image` (MSGR-5.12-ANDROID), with the same field order. */
    fun writePointer(pointer: AttachmentPointer): JsonObject = buildJsonObject {
        put("attachmentId", pointer.attachmentId)
        put("key", b64(pointer.key))
        put("nonce", b64(pointer.nonce))
        put("digest", b64(pointer.digest))
        put("size", pointer.size)
        put("contentType", pointer.contentType)
        pointer.fileName?.let { put("fileName", it) }
        pointer.durationMs?.let { put("duration", it) }
        put("viewOnce", pointer.viewOnce)
        pointer.width?.let { put("width", it) }
        pointer.height?.let { put("height", it) }
        pointer.expireAfterSendSeconds?.let { put("expireAfterSendSeconds", it) }
    }

    /** The pointers of [element]; null when it is missing, empty, or any pointer is unreadable. */
    fun read(element: JsonElement?): List<AttachmentPointer>? {
        val array = element as? JsonArray ?: return null
        if (array.isEmpty()) return null
        return array.map { readPointer(it as? JsonObject ?: return null) ?: return null }
    }

    /** One pointer object, or null when any field is missing, mistyped or mis-sized. */
    fun readPointer(pointer: JsonObject): AttachmentPointer? {
        // The id is interpolated into an authenticated request path on download: refuse anything but one segment.
        val id = pointer.string("attachmentId")?.takeIf(AttachmentPointer::isSafeId) ?: return null
        val key = pointer.bytes("key", AttachmentCipher.KEY_BYTES) ?: return null
        val nonce = pointer.bytes("nonce", AttachmentCipher.NONCE_BYTES) ?: return null
        val digest = pointer.bytes("digest", AttachmentCipher.DIGEST_BYTES) ?: return null
        val size = pointer.number("size")?.longOrNull?.takeIf { it >= 0 } ?: return null
        val contentType = pointer.string("contentType") ?: return null
        val viewOnce = pointer.number("viewOnce")?.booleanOrNull ?: return null
        val optional = readOptional(pointer) ?: return null
        val expiry = if ("expireAfterSendSeconds" in pointer) {
            if (viewOnce || !contentType.startsWith("video/", ignoreCase = true)) return null
            pointer.count("expireAfterSendSeconds", 1)?.toInt()?.takeIf { it <= AttachmentPointer.VIDEO_MAX_SECONDS }
                ?: return null
        } else {
            null
        }
        return AttachmentPointer(
            id,
            key,
            nonce,
            digest,
            size,
            contentType,
            optional.fileName,
            optional.durationMs,
            viewOnce,
            optional.width,
            optional.height,
            expiry,
        )
    }

    /** The optional fields, each null when absent. */
    private class OptionalFields(
        val fileName: String?,
        val durationMs: Long?,
        val width: Int?,
        val height: Int?,
    )

    /** An optional field may be absent, but when present it must be valid: a bad one makes the pointer unreadable. */
    private fun readOptional(pointer: JsonObject): OptionalFields? {
        val fileName = if ("fileName" in pointer) pointer.string("fileName") ?: return null else null
        val duration = if ("duration" in pointer) pointer.count("duration", minimum = 0) ?: return null else null
        val width = if ("width" in pointer) pointer.count("width", minimum = 1)?.toInt() ?: return null else null
        val height = if ("height" in pointer) pointer.count("height", minimum = 1)?.toInt() ?: return null else null
        return OptionalFields(fileName, duration, width, height)
    }

    /** A non-negative integer field at least [minimum] (and within Int range for width/height callers). */
    private fun JsonObject.count(
        name: String,
        minimum: Long,
    ): Long? = number(name)?.longOrNull?.takeIf { it >= minimum && it <= Int.MAX_VALUE }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun JsonObject.bytes(
        name: String,
        length: Int,
    ): ByteArray? {
        val text = string(name) ?: return null
        val decoded =
            try {
                Base64.getDecoder().decode(text)
            } catch (_: IllegalArgumentException) {
                return null
            }
        return decoded.takeIf { it.size == length }
    }

    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeIf { it.isString }?.content
    }

    private fun JsonObject.number(name: String): JsonPrimitive? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeUnless { it.isString }
    }
}
