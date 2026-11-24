package app.msgr.core.content

import app.msgr.core.profile.NicknameRules
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The `nicknameSync` kind's fields (MSGR-18.4-ANDROID; docs/content-schema.md): `timestamp`, `peerAci`, `nickname`,
 * written after `v` and `kind` in exactly that order. Kept apart from [ContentCodec] only to keep that file readable;
 * the rules are the codec's. Every field is required and none may be null: a missing or mistyped one, a peerAci that
 * is not a lowercase UUID, or a nickname that is not "" or 1-32 trimmed user-perceived characters ([NicknameRules])
 * makes the whole document Unsupported — the codec's rejection, so nothing half-read is ever applied.
 */
// detekt ReturnCount: a guard-clause parser — each missing or mistyped field returns null (Unsupported).
@Suppress("ReturnCount")
internal object NicknameSyncJson {
    private const val TIMESTAMP = "timestamp"
    private const val PEER_ACI = "peerAci"
    private const val NICKNAME = "nickname"

    /** A lowercase canonical UUID: the only form of an aci this document carries. */
    private val LOWERCASE_UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    /** True when [aci] is a lowercase canonical UUID. */
    fun isLowercaseUuid(aci: String): Boolean = LOWERCASE_UUID.matches(aci)

    /** [document]'s fields after `v` and `kind`. */
    fun JsonObjectBuilder.putNicknameSync(document: Content.NicknameSync) {
        require(isLowercaseUuid(document.peerAci)) { "peerAci is not a lowercase UUID" }
        require(NicknameRules.isValid(document.nickname)) { "nickname is not a valid nickname" }
        put(TIMESTAMP, document.timestamp)
        put(PEER_ACI, document.peerAci)
        put(NICKNAME, document.nickname)
    }

    /** The document, or null when any field is missing, null, mistyped or out of its rule. */
    fun read(document: JsonObject): Content.NicknameSync? {
        val timestamp = (document[TIMESTAMP] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
        val peerAci = document.string(PEER_ACI)?.takeIf(::isLowercaseUuid) ?: return null
        val nickname = document.string(NICKNAME)?.takeIf(NicknameRules::isValid) ?: return null
        return Content.NicknameSync(timestamp, peerAci, nickname)
    }

    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive
        return primitive?.takeIf { it.isString }?.content
    }
}
