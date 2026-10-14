package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationRow

/** One reactions row (migration 0009, MSGR-5.6-ANDROID): [authorAci]'s one reaction on message [messageId]. */
data class StoredReaction(
    val messageId: String,
    val authorAci: String,
    val emoji: String,
) {
    /** No emoji: what someone reacted with is message content, which never reaches a log line. */
    override fun toString(): String = "StoredReaction(messageId=$messageId)"
}

/** One message_edits row: a [body] an edit replaced at [replacedAt] (MSGR-5.6-ANDROID). */
data class MessageEdit(
    val messageId: String,
    val body: String?,
    val replacedAt: Long,
) {
    override fun toString(): String = "MessageEdit(messageId=$messageId, replacedAt=$replacedAt)"
}

/** One pins row: message [messageId] pinned in [conversationId] at [pinnedAt] (MSGR-5.6-ANDROID). */
data class StoredPin(
    val conversationId: String,
    val messageId: String,
    val pinnedAt: Long,
)

/**
 * The reactions, edits, pins, message-request and block half of the message store (MSGR-5.6-ANDROID). Its own
 * interface so the rules over it ([MessageMutations], [Pins], [MessageRequests]) read as one seam, but every
 * [MessageStore] is one: the rows it touches hang off the same messages and conversations, and the shared
 * MessageStoreContractTest holds the in-memory and SQL stores equal on it too.
 *
 * Mechanics only: who may react, edit or pin, the 24 h window and the 3-pin cap are the rule objects' job. Blocking
 * and not thread-safe beyond each call, like [MessageStore].
 */
// detekt TooManyFunctions: one seam for the five small tables the MSGR-5.6 rules touch together.
@Suppress("TooManyFunctions")
interface MessageActionStore {
    /**
     * The message [senderAci] sent at [sentAt] in [conversationId], or null: how a reaction, edit or pin finds the
     * message it names ([sentAt] is the target's content timestamp). Never a safety-number or timer row.
     */
    fun findMessage(
        conversationId: String,
        senderAci: String,
        sentAt: Long,
    ): MessageRow?

    /** Sets [authorAci]'s reaction on [messageId] to [emoji], replacing any earlier one of theirs. */
    fun putReaction(
        messageId: String,
        authorAci: String,
        emoji: String,
    )

    /** Deletes [authorAci]'s reaction on [messageId]; false when there was none. */
    fun removeReaction(
        messageId: String,
        authorAci: String,
    ): Boolean

    /** Every reaction on each of [messageIds], by message id; a message with none is absent. Author order. */
    fun reactions(messageIds: Collection<String>): Map<String, List<StoredReaction>>

    /**
     * Replaces [messageId]'s body with [body] and sets its edited_at to [editedAt], keeping the old body in
     * message_edits (replaced_at = [editedAt]) — one transaction. False, changing nothing, when there is no such row.
     */
    fun applyEdit(
        messageId: String,
        body: String,
        editedAt: Long,
    ): Boolean

    /** The bodies edits replaced on [messageId], oldest first. */
    fun edits(messageId: String): List<MessageEdit>

    /** Pins [messageId] in [conversationId] at [pinnedAt]; an already pinned message keeps its first pinned_at. */
    fun putPin(
        conversationId: String,
        messageId: String,
        pinnedAt: Long,
    )

    /** Unpins [messageId] from [conversationId]; false when it was not pinned. */
    fun removePin(
        conversationId: String,
        messageId: String,
    ): Boolean

    /** [conversationId]'s pins, oldest pinned_at first. */
    fun pins(conversationId: String): List<StoredPin>

    /** Sets whether [conversationId] is a message request (Accept clears it). */
    fun setRequest(
        conversationId: String,
        request: Boolean,
    )

    /**
     * Sets conversations.blocked for the direct conversation with [peerAci]. Blocking an aci with no conversation
     * creates one (at [now], as a request, so it never reaches the main list) to hold the flag — the server's block
     * list can name accounts this device never talked to; unblocking one with none is a no-op.
     */
    fun setBlocked(
        peerAci: String,
        blocked: Boolean,
        now: Long,
    )

    /** Every blocked direct conversation, most recent first (Privacy → Blocked users). */
    fun blockedConversations(): List<ConversationRow>

    /** Records that the user reported [aci] at [reportedAt] — a local row only; no server report route exists. */
    fun insertReport(
        aci: String,
        reportedAt: Long,
    )

    /** When [aci] was reported on this device, latest first; empty when never. */
    fun reports(aci: String): List<Long>

    /** What [findMessage] may return. */
    companion object {
        /** The kinds a reaction, edit or pin can name: what someone sent, never a timer, notice or unreadable row. */
        val TARGET_KINDS: Set<MessageKind> =
            setOf(MessageKind.Text, MessageKind.Voice, MessageKind.ViewOnce, MessageKind.Attachment)
    }
}
