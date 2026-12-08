package app.msgr.core.content

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The `groupDisband` kind's fields (MSGR-33.13-ANDROID; docs/content-schema.md, vector `group-disband`): `groupId` and
 * `timestamp`, both required. The disband contract shared with the server, iOS and desktop writes the document with
 * its keys in ascending order (`groupId`, `kind`, `timestamp`, `v`), so [ContentCodec.encodeJson] sorts it like a
 * story reply; reading is key-order tolerant. The groupId becomes a request path segment (GET /groups/{id}), so it must
 * pass [AttachmentPointer.isSafeId], or the whole document is Unsupported.
 */
internal object GroupDisbandJson {
    private const val GROUP_ID = "groupId"
    private const val TIMESTAMP = "timestamp"

    /** [document]'s fields after `v` and `kind` (the codec sorts them). */
    fun JsonObjectBuilder.putGroupDisband(document: Content.GroupDisband) {
        require(AttachmentPointer.isSafeId(document.groupId)) { "groupId is not one safe path segment" }
        put(GROUP_ID, document.groupId)
        put(TIMESTAMP, document.timestamp)
    }

    /** The document, or null when a field is missing, mistyped or (the groupId) not one safe path segment. */
    fun read(document: JsonObject): Content.GroupDisband? {
        val groupId =
            (document[GROUP_ID] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(AttachmentPointer::isSafeId)
        val timestamp = (document[TIMESTAMP] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        return if (groupId != null && timestamp != null) Content.GroupDisband(groupId, timestamp) else null
    }
}
