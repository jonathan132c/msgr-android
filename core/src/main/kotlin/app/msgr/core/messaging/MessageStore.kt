package app.msgr.core.messaging

import app.msgr.core.calls.CallHistoryEntry
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.MessagePreviewLine
import app.msgr.core.content.AttachmentPointer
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
    /** A text message. */
    Text("text"),

    /** "<who> set disappearing messages to <timer>": [MessageRow.body] holds the new timer in seconds. */
    TimerUpdate("timer_update"),

    /** A document this build could not read; rendered as "Unsupported message". */
    Unsupported("unsupported"),

    /** A voice note (MSGR-5.4-ANDROID): one audio/mp4 attachment; [MessageRow.body] holds its duration in ms. */
    Voice("voice"),

    /** A view-once photo (MSGR-5.4-ANDROID): one image attachment, opened once and then deleted. */
    ViewOnce("view_once"),

    /** Photos or files (MSGR-5.4-ANDROID): [MessageRow.attachments] holds one or more. */
    Attachment("attachment"),

    /**
     * "Your safety number with <name> has changed" (MSGR-2.6-ANDROID): a system row the receiver stores just above
     * the first message that arrived under a peer's new identity key. [MessageRow.body] is null — the name comes
     * from the conversation at render time, so a later rename shows. Never the chat-list preview, never unread.
     */
    SafetyNumberChange("safety_number_change"),

    /**
     * "Missed voice call" / "Voice call · 1:05" (MSGR-8.2-ANDROID): a system row for a 1:1 call that ended.
     * [MessageRow.body] is app.msgr.core.calls.CallRecord's JSON (outcome, video, durationMs, and since MSGR-8.7 the
     * callId) — never an SDP. The Calls tab's history is these rows (MSGR-8.7-ANDROID).
     */
    Call("call"),

    /**
     * "You added Mara and Jonas" (MSGR-6.4-ANDROID): the system row this device writes into a group's transcript after
     * its PATCH /groups/{id} added people. [MessageRow.body] holds the added people's first names as a JSON array
     * (app.msgr.core.groups.AddMembersRules.namesBody), joined at render time. Never the chat-list preview, never
     * unread, never archived. An older build reads the stored text as [Unsupported].
     */
    MembersAdded("members_added"),

    /**
     * A story reaction (MSGR-23.5-ANDROID): "You reacted ❤️ to <Name>'s story" when [MessageRow.senderAci] is this
     * account, "<Name> reacted ❤️ to your story" otherwise. [MessageRow.body] is the emoji; the name comes from the
     * conversation at render time. Never a reactions-table entry, never the chat-list preview, never unread, never
     * archived. No migration (messages.kind is free TEXT); an older build reads it as [Unsupported].
     */
    StoryReaction("story_reaction"),

    /**
     * A direct chat's screenshot requirement changed (MSGR-33.9-ANDROID): [MessageRow.body] is "true" or "false", the
     * NEW requirement of [MessageRow.senderAci] of the other person. "You required screenshot blocking" when this
     * account sent it, "<Name> requires screenshot blocking" otherwise (app.msgr.core.screenshots.ScreenshotPrivacy
     * owns the sentences). An outgoing one is also what the outbox sends as the screenshotPolicy document. No
     * migration (messages.kind is free TEXT); never archived by a backup; an older build reads it as [Unsupported].
     */
    ScreenshotPolicy("screenshot_policy"),

    /**
     * A group's screenshot requirement changed (MSGR-33.9-ANDROID): [MessageRow.body] is "true" or "false". The
     * admin's own device writes it as an outgoing row ("You required screenshot blocking"); every other member's
     * device writes the system row "Screenshot blocking is now required in this group" when a fetch shows the flag
     * changed. Never sent, never archived.
     */
    GroupScreenshotPolicy("group_screenshot_policy"),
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
 *
 * Disappearing messages (migration 0009, MSGR-5.2-ANDROID): [expireTimerSeconds] is the timer the row was sent or
 * received under (0 = never); [expireAt] is when it is deleted — set at send for an outgoing row, and only at [readAt]
 * (first display) for an incoming one ([ExpiryRules]); [backupExcluded] marks a timer under one day.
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
    /** The row's attachments in pointer order (migration 0006, MSGR-5.4-ANDROID); empty for every other kind. */
    val attachments: List<StoredAttachment> = emptyList(),
    /** When this device first displayed an incoming row (MSGR-5.2-ANDROID); null until then, and for outgoing rows. */
    val readAt: Long? = null,
    /** The disappearing-message timer this row carries, in seconds; 0 = it never expires (MSGR-5.2-ANDROID). */
    val expireTimerSeconds: Int = 0,
    /** True when the row's timer is under one day: MSGR-9.2-ANDROID's backups never include it (MSGR-5.2-ANDROID). */
    val backupExcluded: Boolean = false,
    /**
     * True when this incoming group message mentions this account (MSGR-6.2-ANDROID). Read by the preview rule as it
     * is inserted — `mention: true` in preview_meta draws the chat-list "@" badge — and not a stored column.
     */
    val mentionsSelf: Boolean = false,
    /**
     * The text's link preview (migration 0013, MSGR-5.12-ANDROID), or null. Its thumbnail, when it has one, is the
     * attachment at [StoredLinkPreview.imageIndex] in [attachments], so it downloads, expires and is deleted by the
     * MSGR-5.4 attachment lifecycle like any other.
     */
    val linkPreview: StoredLinkPreview? = null,
    /**
     * The story this text replies to (migration 0019, MSGR-23.5-ANDROID), or null: every retry re-sends its
     * `storyContext`, and the bubble draws its quote block from it.
     */
    val storyQuote: StoredStoryQuote? = null,
) {
    /** Id and status only: a row carries a body and a quote, neither of which may reach a log line. */
    override fun toString(): String = "MessageRow(id=$id, status=$status)"
}

/**
 * Where one attachment of a message stands on THIS device, stored as attachments.state (migration 0006). Incoming:
 * Pending until downloaded, then Ready (the plaintext is in the encrypted attachment store) or Failed ("Couldn't open
 * attachment"); a view-once photo becomes Viewed once its viewer closes and its file is gone. Outgoing: Ready while a
 * local copy exists, Viewed for a view-once photo, whose original this device never keeps.
 */
enum class AttachmentState(
    val sql: String,
) {
    Pending("pending"),
    Ready("ready"),
    Failed("failed"),
    Viewed("viewed"),
    ;

    /** Lookup from the stored TEXT. */
    companion object {
        /** The state stored as [sql]; an unknown value reads as [Failed], which renders and is never fetched. */
        fun fromSql(sql: String?): AttachmentState = entries.firstOrNull { it.sql == sql } ?: Failed
    }
}

/**
 * One attachments row: attachment [index] of its message, the [pointer] that opens it, its [state] here and, for an
 * outgoing one, the outbox ciphertext file still waiting to be deleted once the message is sent.
 */
data class StoredAttachment(
    val index: Int,
    val pointer: AttachmentPointer,
    val state: AttachmentState,
    val outboxFile: String? = null,
) {
    override fun toString(): String = "StoredAttachment(index=$index, state=$state)"
}

/**
 * One message_link_previews row (migration 0013, MSGR-5.12-ANDROID): the preview a text carries — its [url] (exactly
 * one of the body's links), [title], [description], and the index of its thumbnail among the row's attachments
 * ([imageIndex], null without one). Deleted with its message, in the same transaction.
 */
data class StoredLinkPreview(
    val url: String,
    val title: String? = null,
    val description: String? = null,
    val imageIndex: Int? = null,
) {
    /** Presence flags only: the url, title and description are message content. */
    override fun toString(): String {
        val parts = "title=${title != null}, description=${description != null}, image=${imageIndex != null}"
        return "StoredLinkPreview($parts)"
    }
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
 * Reactions, edits, pins, message requests and blocks (MSGR-5.6-ANDROID) are the inherited [MessageActionStore]; the
 * secure-backup reads, the restore write and backup_media (MSGR-9.2-ANDROID) are the inherited [BackupRowStore].
 *
 * Blocking and not required to be thread-safe beyond each single call: callers serialize (:app runs every call on
 * msgr.db's single-writer dispatcher).
 */
// detekt TooManyFunctions: one seam for the two tables the messaging rules touch together; splitting it would split
// the contract test that keeps the in-memory and SQL stores equal.
@Suppress("TooManyFunctions")
interface MessageStore :
    MessageActionStore,
    BackupRowStore {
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
     * kind from the same sender at the same sentAt (a re-delivered envelope). Every kind but a timer change becomes the
     * conversation's preview (app.msgr.core.chatlist.MessagePreview); an [incoming] one also adds one to its unread
     * count. The row's [MessageRow.attachments] and [MessageRow.linkPreview] (MSGR-5.12-ANDROID) are stored with it,
     * in the same transaction, and every read of the row returns them.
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

    /**
     * The newest [limit] call rows ([MessageKind.Call]) of every conversation, newest first (sentAt, then the later
     * insert first), each with its conversation (MSGR-8.7-ANDROID): the Calls tab's history, read from the same rows
     * the conversation shows, so the two never disagree. [limit] must be positive.
     */
    fun callHistory(limit: Int): List<CallHistoryEntry>

    /**
     * Up to [limit] messages of [conversationId] just older than its newest [skip], oldest first: one page walking
     * back through the history, so a reader that must look past [latestMessages]' window (ExpiryWorker's preview
     * rewrite, MSGR-11.26-ANDROID) never holds more than [limit] rows at once. [limit] must be positive and [skip] not
     * negative; a page shorter than [limit] is the oldest one.
     */
    fun olderMessages(
        conversationId: String,
        skip: Int,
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
     * Marks every unread (Delivered) message [peerAci] sent in [conversationId] Read at [now] and clears the unread
     * count. Each marked row records [now] as its read_at and, when it carries a timer, starts its countdown there
     * ([ExpiryRules.onRead], MSGR-5.2-ANDROID). Returns the sentAt of each message it marked, oldest first — what a
     * read receipt names.
     */
    fun markIncomingRead(
        conversationId: String,
        peerAci: String,
        now: Long,
    ): List<Long>

    /**
     * [markIncomingRead] for a conversation with many senders (a group, MSGR-6.2-ANDROID): every unread (Delivered)
     * message of [conversationId] not sent by [selfAci] is marked Read at [now], each starting its countdown there
     * ([ExpiryRules.onRead]), and the unread count clears. Returns their sentAts, oldest first.
     */
    fun markConversationRead(
        conversationId: String,
        selfAci: String,
        now: Long,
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

    /**
     * Sets attachment [index] of message [messageId] to [state] (MSGR-5.4-ANDROID); false when there is no such
     * attachment. A row's attachments are written by [insertMessage], in the same transaction as the row.
     */
    fun setAttachmentState(
        messageId: String,
        index: Int,
        state: AttachmentState,
    ): Boolean

    /** Every message with at least one [AttachmentState.Pending] attachment, oldest first: what is left to download. */
    fun pendingDownloads(): List<MessageRow>

    /** The earliest expire_at of any message, or null when none expires (MSGR-5.2-ANDROID): when it is next due. */
    fun earliestExpireAt(): Long?

    /**
     * At most [limit] messages whose expire_at is at or before [now] (MSGR-5.2-ANDROID), earliest expire_at first (then
     * oldest sent first), with their attachments — what [ExpiryWorker] deletes, files first, then the rows through
     * [deleteMessages]. Bounded (MSGR-11.26-ANDROID): a backlog left by a long-dead process is read and deleted one
     * batch at a time, never all at once. [limit] must be positive.
     */
    fun expiredMessages(
        now: Long,
        limit: Int,
    ): List<MessageRow>

    /**
     * Deletes the messages [ids] with their attachments and outbox rows, in one transaction (MSGR-5.2-ANDROID), and
     * with their reactions, edit history and pins (MSGR-5.6-ANDROID) and link preview (MSGR-5.12-ANDROID), so nothing
     * of an expired message outlives it.
     * Neither the preview nor the unread count changes here: [setPreviews] rewrites the preview. Returns how many rows
     * went.
     *
     * A reply keeps its own copy of the text it quotes, so in the same transaction every reply in the same
     * conversation that quotes a deleted message (quote author = its sender, quote timestamp = its sentAt) loses that
     * copy: its [MessageRow.quote] stays, naming the author and timestamp, with empty text (MSGR-11.26-ANDROID) — an
     * expired body must not outlive its row inside a reply.
     */
    fun deleteMessages(ids: Collection<String>): Int

    /**
     * Sets [conversationId]'s chat-list preview to [preview], or clears it when null (MSGR-5.2-ANDROID: the newest
     * message left after an expiry). last_message_at and the unread count are left as they are.
     */
    fun setPreview(
        conversationId: String,
        preview: MessagePreviewLine?,
    )

    /**
     * [setPreview] for every conversation of [previews] at once, as ONE write (MSGR-11.26-ANDROID): an expiry pass that
     * touched K conversations makes the chat list re-read once, not K times. Empty: a no-op.
     */
    fun setPreviews(previews: Map<String, MessagePreviewLine?>)
}
