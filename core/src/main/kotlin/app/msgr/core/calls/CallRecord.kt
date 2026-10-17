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
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/** How a call ended, as the call system row records it (MSGR-8.2-ANDROID). */
enum class CallOutcome(
    val wire: String,
) {
    /** An incoming call that was never answered: rang out, declined, or the caller gave up. */
    Missed("missed"),

    /** A call that connected (with its duration), or an outgoing one that never did (0:00). */
    Ended("ended"),
}

/**
 * What one finished call leaves in its conversation (MSGR-8.2-ANDROID): a [MessageKind.Call] row whose body is this
 * value's JSON, and the chat-list preview "Missed voice call" or "Voice call · m:ss". Holds no SDP, candidate or audio
 * level — nothing about the call's network path is ever persisted.
 */
data class CallRecord(
    val outcome: CallOutcome,
    val video: Boolean,
    val durationMs: Long = 0L,
) {
    /** The row body: `{"outcome":…,"video":…,"durationMs":…}`. */
    fun toBody(): String = buildJsonObject {
        put(OUTCOME, outcome.wire)
        put(VIDEO, video)
        put(DURATION, durationMs)
    }.toString()

    /** The line the conversation and the chat list show: "Missed voice call", "Video call · 1:05". */
    fun summary(): String {
        val medium = if (video) "video" else "voice"
        return when (outcome) {
            CallOutcome.Missed -> "Missed $medium call"
            CallOutcome.Ended -> "${medium.replaceFirstChar(Char::uppercaseChar)} call · " +
                ChatListFormat.duration(durationMs)
        }
    }

    /** Reading a stored body back. */
    companion object {
        private const val OUTCOME = "outcome"
        private const val VIDEO = "video"
        private const val DURATION = "durationMs"

        /** [body] as a record; null when it is not one (the row then renders as an ended voice call of 0:00). */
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
            return if (outcome != null && video != null && duration != null) {
                CallRecord(outcome, video, duration)
            } else {
                null
            }
        }

        /**
         * Stores [record] as a call row in the conversation with [peerAci] (created when there is none, as a call can
         * only be placed from or answered in a chat). A missed call is incoming and adds one unread; an ended call
         * does not. [outgoing] names this device as the caller ([selfAci] is then the row's sender).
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
        ): MessageRow {
            val conversation = messages.directConversation(peerAci, now)
            val row =
                MessageRow(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversation.id,
                    senderAci = if (outgoing) selfAci else peerAci,
                    sentAt = startedAt,
                    receivedAt = now,
                    body = record.toBody(),
                    // No status: a call row is local, so it is never named by a read receipt to the peer.
                    status = null,
                    kind = MessageKind.Call,
                )
            messages.insertMessage(row, incoming = record.outcome == CallOutcome.Missed)
            return row
        }
    }
}
