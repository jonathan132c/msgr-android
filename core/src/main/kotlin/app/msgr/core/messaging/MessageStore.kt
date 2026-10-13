package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Quote

/**
 * A message's delivery state, stored as messages.status (migration 0004). Outgoing rows run
 * Sending → Sent → Delivered → Read, or end Failed; an incoming row is Delivered (unread) until it is Read.
 */
enum class MessageStatus(
    val sql: String,
) {
    Sending("sending"),
    Sent("sent"),
    Delivered("delivered"),
    Read("read"),
    Failed("failed"),
    ;

    /**
     * The status after an event that says [target]: never backwards (a late delivery receipt leaves a Read row
     * Read), Failed only from Sending, and Failed is sticky — only an explicit retry ([MessageStore.retryFailed])
     * leaves it.
     */
    fun advance(target: MessageStatus): MessageStatus = when {
        this == Failed -> Failed
        target == Failed -> if (this == Sending) Failed else this
        target.ordinal > ordinal -> target
        else -> this
    }

    /** Lookup from the stored TEXT. */
    companion object {
        /** The status stored as [sql], or null for NULL or a value this build does not know. */
        fun fromSql(sql: String?): MessageStatus? = entries.firstOrNull { it.sql == sql }
    }
}

/** What a messages row renders as, stored as messages.kind. */
enum class MessageKind(
    val sql: String,
) {
    /** A text message (the only kind this ticket sends). */
    Text("text"),

    /** "<who> set disappearing messages to <timer>": [MessageRow.body] holds the new timer in seconds. */
    TimerUpdate("timer_update"),

    /** A document this build could not read; rendered as "Unsupported message". */
    Unsupported("unsupported"),

    /** A voice note until attachments land (MSGR-5.4-ANDROID): [MessageRow.body] holds its duration in ms. */
    VoicePlaceholder("voice"),

    /** A view-once photo until attachments land (MSGR-5.4-ANDROID). */
    ViewOncePlaceholder("view_once"),

    /**
     * "Your safety number with <name> has changed" (MSGR-2.6-ANDROID): a system row the receiver stores just above
     * the first message that arrived under a peer's new identity key. [MessageRow.body] is null — the name comes
     * from the conversation at render time, so a later rename shows. Never the chat-list preview, never unread.
     */
    SafetyNumberChange("safety_number_change"),
    ;

    /** Lookup from the stored TEXT, and the text an unreadable document shows as. */
    companion object {
        /** What an [Unsupported] row reads as, in the conversation and as the chat-list preview. */
        const val UNSUPPORTED_TEXT = "Unsupported message"

        /** The kind stored as [sql]; an unknown value renders as [Unsupported] rather than hiding the row. */
        fun fromSql(sql: String?): MessageKind = entries.firstOrNull { it.sql == sql } ?: Unsupported
    }
}

/**
 * One row of msgr.db's messages table (migration 0004, MSGR-3.6-ANDROID). [sentAt] is the sender's content
 * timestamp — the id receipts and quotes name the message by, together with [senderAci].
 */
data class MessageRow(
    val id: String,
    val conversationId: String,
    val senderAci: String,
    val sentAt: Long,
    val receivedAt: Long? = null,
    val body: String? = null,
    val status: MessageStatus? = null,
    val quote: Quote? = null,
    val editedAt: Long? = null,
    val expireAt: Long? = null,
    val kind: MessageKind = MessageKind.Text,
) {
    /** Id and status only: a row carries a body and a quote, neither of which may reach a log line. */
    override fun toString(): String = "MessageRow(id=$id, status=$status)"
}

/** One outbox row: [attempts] failed sends so far, and when the next one is due (epoch ms). */
data class OutboxEntry(
    val messageId: String,
    val attempts: Int,
    val nextAttemptAt: Long,
)

/**
 * The messages + outbox seam :core's messaging code writes through (MSGR-3.6-ANDROID), so the sender, receiver and
 * outbox stay pure JVM. [InMemoryMessageStore] backs the unit tests; :app's MessageDao implements it over msgr.db,
 * and the shared MessageStoreContractTest holds the two together.
 *
 * Blocking and not required to be thread-safe beyond each single call: callers serialize (:app runs every call on
 * msgr.db's single-writer dispatcher).
 */
// detekt TooManyFunctions: one seam for the two tables the messaging rules touch together; splitting it would split
// the contract test that keeps the in-memory and SQL stores equal.
@Suppress("TooManyFunctions")
interface MessageStore {
    /** The conversation [id], or null when there is none. */
    fun conversation(id: String): ConversationRow?

    /**
     * The direct conversation with [peerAci], or null; never creates one. For content that can only refer to an
     * existing conversation — a receipt names this device's own messages (MSGR-11.18-ANDROID).
     */
    fun findDirectConversation(peerAci: String): ConversationRow?

    /**
     * The direct conversation with [peerAci], created (titled with the aci, at [now]) when there is none. A created
     * one is a message request when [request] is set — content no one asked for, kept out of the main chat list
     * (MSGR-11.18-ANDROID); an existing conversation is returned as it is, whatever [request] says.
     */
    fun directConversation(
        peerAci: String,
        now: Long,
        request: Boolean = false,
    ): ConversationRow

    /**
     * Inserts [row]. Returns false, changing nothing else, when the conversation already holds a message of the same
     * kind from the same sender at the same sentAt (a re-delivered envelope). A Text or Unsupported row becomes the
     * conversation's preview; an [incoming] one also adds one to its unread count.
     *
     * With an [envelopeGuid] (MSGR-3.7-ANDROID) the guid is recorded as processed in the SAME transaction as the
     * insert — and recorded too when the insert is refused as a duplicate — so a crash can never leave a stored
     * message whose envelope would be decrypted (and acked) a second time.
     */
    fun insertMessage(
        row: MessageRow,
        incoming: Boolean,
        envelopeGuid: String? = null,
    ): Boolean

    /** True once envelope [guid] was recorded by [recordProcessed] or [insertMessage] (MSGR-3.7-ANDROID). */
    fun isProcessed(guid: String): Boolean

    /**
     * Records envelope [guid] as processed at [processedAt]; [quarantined] marks one that did not decrypt and was
     * acknowledged anyway. Insert-or-ignore: a guid already recorded keeps its first row, so a second call is a no-op.
     */
    fun recordProcessed(
        guid: String,
        processedAt: Long,
        quarantined: Boolean,
    )

    /** True when envelope [guid] was recorded as quarantined (did not decrypt). */
    fun isQuarantined(guid: String): Boolean

    /** Deletes every processed-envelope row older than [cutoff] (processed_at < cutoff); returns how many. */
    fun pruneProcessedBefore(cutoff: Long): Int

    /** The message [id], or null. */
    fun message(id: String): MessageRow?

    /** Every message of [conversationId], oldest first. */
    fun messages(conversationId: String): List<MessageRow>

    /**
     * The newest [limit] messages of [conversationId], oldest first — the window the conversation screen shows, so a
     * re-read after a write costs the window, not the whole history (MSGR-11.18-ANDROID). [limit] must be positive.
     */
    fun latestMessages(
        conversationId: String,
        limit: Int,
    ): List<MessageRow>

    /** Moves message [id] towards [target] by [MessageStatus.advance]; returns the resulting status, or null. */
    fun advanceStatus(
        id: String,
        target: MessageStatus,
    ): MessageStatus?

    /**
     * A receipt: moves every message of [conversationId] sent by [senderAci] at one of [sentAts] towards [target]
     * ([MessageStatus.advance], so never backwards). Returns how many rows changed.
     */
    fun advanceStatus(
        conversationId: String,
        senderAci: String,
        sentAts: Collection<Long>,
        target: MessageStatus,
    ): Int

    /** Failed → Sending for message [id] (tap to retry); false when it is not Failed. sentAt never changes. */
    fun retryFailed(id: String): Boolean

    /**
     * Marks every unread (Delivered) message [peerAci] sent in [conversationId] Read and clears the unread count.
     * Returns the sentAt of each message it marked, oldest first — what a read receipt names.
     */
    fun markIncomingRead(
        conversationId: String,
        peerAci: String,
    ): List<Long>

    /** Sets [conversationId]'s disappearing-message timer (0 = off). */
    fun setExpireTimer(
        conversationId: String,
        seconds: Int,
    )

    /** Inserts or replaces the outbox row for [entry]'s message. */
    fun putOutbox(entry: OutboxEntry)

    /** The outbox row of [messageId], or null. */
    fun outbox(messageId: String): OutboxEntry?

    /** Outbox rows due at [now] (nextAttemptAt <= now), earliest first. */
    fun dueOutbox(now: Long): List<OutboxEntry>

    /** The earliest nextAttemptAt in the outbox, or null when it is empty. */
    fun nextOutboxAttemptAt(): Long?

    /** Deletes [messageId]'s outbox row; a no-op when there is none. */
    fun removeOutbox(messageId: String)
}
