package app.msgr.core.content

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The five call signaling messages (MSGR-8.2-ANDROID), with their wire names. */
enum class CallMessageType(
    val wire: String,
) {
    Offer("offer"),
    Answer("answer"),
    Ice("ice"),
    Hangup("hangup"),
    Busy("busy"),
}

/** Why a call ended, as a hangup's optional `reason` (MSGR-8.2-ANDROID). */
enum class CallEndReason(
    val wire: String,
) {
    /** Either side left the call. */
    Normal("normal"),

    /** An outgoing call rang for 60 s unanswered. */
    Timeout("timeout"),

    /** The callee declined an incoming call. */
    Declined("declined"),

    /** The media connection could not be set up or was lost. */
    Failed("failed"),
}

/**
 * One trickled ICE candidate (MSGR-8.2-ANDROID): WebRTC's sdpMid, sdpMLineIndex and candidate line. The line names a
 * network address, so toString never prints it.
 */
data class IceCandidate(
    val sdpMid: String,
    val sdpMLineIndex: Int,
    val candidate: String,
) {
    override fun toString(): String = "IceCandidate(sdpMLineIndex=$sdpMLineIndex)"
}

/**
 * The `call` kind's fields (MSGR-8.2-ANDROID; docs/content-schema.md): callId, type, optional sdp, optional
 * candidates (each sdpMid, sdpMLineIndex, candidate), video, optional reason. Kept apart from [ContentCodec] only to
 * keep that file readable; the rules are the codec's. An offer or answer without an SDP, an ice message without a
 * candidate, or any mistyped field makes the document Unsupported.
 */
// detekt ReturnCount: a guard-clause parser — each missing or mistyped field returns null (Unsupported).
@Suppress("ReturnCount")
internal object CallJson {
    /** The longest callId read: it is a random id the caller minted, never a path segment, but still bounded. */
    private const val MAX_CALL_ID = 128

    fun JsonObjectBuilder.putCall(call: Content.Call) {
        put("callId", call.callId)
        put("type", call.type.wire)
        call.sdp?.let { put("sdp", it) }
        call.candidates?.let { candidates ->
            putJsonArray("candidates") {
                candidates.forEach { candidate ->
                    add(
                        buildJsonObject {
                            put("sdpMid", candidate.sdpMid)
                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                            put("candidate", candidate.candidate)
                        },
                    )
                }
            }
        }
        put("video", call.video)
        call.reason?.let { put("reason", it.wire) }
    }

    fun read(document: JsonObject): Content.Call? {
        val callId = document.string("callId")?.takeIf { it.isNotEmpty() && it.length <= MAX_CALL_ID } ?: return null
        val type = CallMessageType.entries.firstOrNull { it.wire == document.string("type") } ?: return null
        val sdp = if ("sdp" in document) document.string("sdp") ?: return null else null
        val candidates = if ("candidates" in document) readCandidates(document["candidates"]) ?: return null else null
        val video = document.number("video")?.booleanOrNull ?: return null
        val reason = if ("reason" in document) readReason(document) ?: return null else null
        val complete = complete(type, sdp, candidates)
        return if (complete) Content.Call(callId, type, sdp, candidates, video, reason) else null
    }

    private fun readReason(document: JsonObject): CallEndReason? = CallEndReason.entries.firstOrNull {
        it.wire == document.string("reason")
    }

    /** An offer or answer needs its SDP, an ice message at least one candidate; hangup and busy need neither. */
    private fun complete(
        type: CallMessageType,
        sdp: String?,
        candidates: List<IceCandidate>?,
    ): Boolean = when (type) {
        CallMessageType.Offer, CallMessageType.Answer -> !sdp.isNullOrEmpty()
        CallMessageType.Ice -> !candidates.isNullOrEmpty()
        CallMessageType.Hangup, CallMessageType.Busy -> true
    }

    private fun readCandidates(element: Any?): List<IceCandidate>? {
        val array = element as? JsonArray ?: return null
        return array.map { item ->
            val candidate = item as? JsonObject ?: return null
            IceCandidate(
                sdpMid = candidate.string("sdpMid") ?: return null,
                sdpMLineIndex = candidate.number("sdpMLineIndex")?.intOrNull?.takeIf { it >= 0 } ?: return null,
                candidate = candidate.string("candidate") ?: return null,
            )
        }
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
