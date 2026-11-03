package app.msgr.core.calls

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStore
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/** How a call ended, as the call system row records it (MSGR-8.2-ANDROID; Declined/Unanswered MSGR-8.7-ANDROID). */
enum class CallOutcome(
    val wire: String,
) {
    /** An incoming call that was never answered: it rang out, or the caller gave up. */
    Missed("missed"),

    /** A call that connected, with its duration (before MSGR-8.7 also an outgoing one that never connected, 0:00). */
    Ended("ended"),

    /** An incoming call the user declined (MSGR-8.7-ANDROID; stored as [Missed] before it). */
    Declined("declined"),

    /** An outgoing call that never connected — cancelled, busy, failed or unanswered (MSGR-8.7-ANDROID). */
    Unanswered("unanswered"),
}

/**
 * What one finished call leaves in its conversation (MSGR-8.2-ANDROID): a [MessageKind.Call] row whose body is this
 * value's JSON, and the chat-list preview "Missed voice call" or "Voice call · m:ss". It is also the Calls tab's
 * history record (MSGR-8.7-ANDROID), keyed by [callId] so a repeated terminal callback stores it once. Holds no SDP,
 * candidate or audio level — nothing about the call's network path is ever persisted.
 */
data class CallRecord(
    val outcome: CallOutcome,
    val video: Boolean,
    val durationMs: Long = 0L,
    /** The call's id (MSGR-8.7-ANDROID); null for a row stored before it was recorded. */
    val callId: String? = null,
) {
    /** The row body: `{"outcome":…,"video":…,"durationMs":…,"callId":…}` (callId only when known). */
    fun toBody(): String = buildJsonObject {
        put(OUTCOME, outcome.wire)
        put(VIDEO, video)
        put(DURATION, durationMs)
        callId?.let { put(CALL_ID, it) }
    }.toString()

    /**
     * The line the conversation and the chat list show: "Missed voice call", "Video call · 1:05", "Declined voice
     * call", "Unanswered video call".
     */
    fun summary(): String {
        val medium = if (video) "video" else "voice"
        return when (outcome) {
            CallOutcome.Missed -> "Missed $medium call"
            CallOutcome.Declined -> "Declined $medium call"
            CallOutcome.Unanswered -> "Unanswered $medium call"
            CallOutcome.Ended -> "${medium.replaceFirstChar(Char::uppercaseChar)} call · " +
                ChatListFormat.duration(durationMs)
        }
    }

    /** Reading a stored body back. */
    companion object {
        private const val OUTCOME = "outcome"
        private const val VIDEO = "video"
        private const val DURATION = "durationMs"
        private const val CALL_ID = "callId"

        /** The message id prefix of a call row whose call id is known (MSGR-8.7-ANDROID). */
        private const val ROW_ID_PREFIX = "call-"

        /**
         * [body] as a record; null when it is not one (the row then renders as an ended voice call of 0:00). A body
         * without a callId (stored before MSGR-8.7-ANDROID) still reads, with a null [callId].
         */
        fun fromBody(body: String?): CallRecord? {
            val json =
                try {
                    body?.let { Json.parseToJsonElement(it) as? JsonObject }
                } catch (_: SerializationException) {
                    null
                } ?: return null
            val outcome = CallOutcome.entries.firstOrNull { it.wire == (json[OUTCOME] as? JsonPrimitive)?.content }
            val video = (json[VIDEO] as? JsonPrimitive)?.booleanOrNull
            val duration = (json[DURATION] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L)
            val callId = (json[CALL_ID] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            return if (outcome != null && video != null && duration != null) {
                CallRecord(outcome, video, duration, callId)
            } else {
                null
            }
        }

        /**
         * The messages-row id of [record] in the conversation with [peerAci]: derived from the peer and its call id
         * when known (MSGR-8.7-ANDROID), so storing the same call twice — a repeated hangup, a second terminal
         * callback, or a retry after the process restarted — is a refused duplicate in every [MessageStore], whatever
         * its startedAt; a random id otherwise.
         *
         * Scoped to the peer (MSGR-11.45-ANDROID): an incoming call's callId is chosen by the remote caller, so an
         * unscoped `call-<callId>` let one peer reuse another conversation's callId and have its own record refused —
         * or pre-empt the other's — through the store's id dedup. Rows stored before the scoping keep `call-<callId>`;
         * the same call re-stored after the upgrade computes the scoped id once, and the store's (conversation, sender,
         * sentAt, kind) duplicate check still refuses an identical re-store.
         */
        fun rowId(
            record: CallRecord,
            peerAci: String,
        ): String {
            val callId = record.callId ?: return UUID.randomUUID().toString()
            return "$ROW_ID_PREFIX$peerAci:$callId"
        }

        /**
         * Stores [record] as a call row in the conversation with [peerAci] (created when there is none, as a call can
         * only be placed from or answered in a chat). A missed incoming call adds one unread; nothing else does.
         * [outgoing] names this device as the caller ([selfAci] is then the row's sender). Returns the row, or null
         * when the store already holds this call (MSGR-8.7-ANDROID: one history record per call).
         */
        // detekt LongParameterList: each value is one fact of the finished call; a bundle adds a type for one call.
        @Suppress("LongParameterList")
        fun store(
            messages: MessageStore,
            peerAci: String,
            selfAci: String,
            outgoing: Boolean,
            record: CallRecord,
            startedAt: Long,
            now: Long,
        ): MessageRow? {
            val conversation = messages.directConversation(peerAci, now)
            val row =
                MessageRow(
                    id = rowId(record, peerAci),
                    conversationId = conversation.id,
                    senderAci = if (outgoing) selfAci else peerAci,
                    sentAt = startedAt,
                    receivedAt = now,
                    body = record.toBody(),
                    // No status: a call row is local, so it is never named by a read receipt to the peer.
                    status = null,
                    kind = MessageKind.Call,
                )
            val missed = !outgoing && record.outcome == CallOutcome.Missed
            return row.takeIf { messages.insertMessage(row, incoming = missed) }
        }
    }
}
