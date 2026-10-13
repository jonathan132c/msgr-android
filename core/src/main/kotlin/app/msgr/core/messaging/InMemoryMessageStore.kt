package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.PreviewKind
import java.util.UUID

/**
 * [MessageStore] in memory: the store the :core messaging tests run against, held equal to msgr.db's MessageDao by
 * the shared contract. Every call is synchronized, so it is safe to share between test threads.
 */
// detekt TooManyFunctions: it implements the MessageStore seam, which is one interface on purpose.
@Suppress("TooManyFunctions")
class InMemoryMessageStore : MessageStore {
    private val conversations = LinkedHashMap<String, ConversationRow>()
    private val rows = LinkedHashMap<String, MessageRow>()
    private val outboxRows = HashMap<String, OutboxEntry>()
    private val processed = HashMap<String, Processed>()

    /** Inserts or replaces [row] (tests seed conversations with it). */
    @Synchronized
    fun putConversation(row: ConversationRow) {
        conversations[row.id] = row
    }

    @Synchronized
    override fun conversation(id: String): ConversationRow? = conversations[id]

    @Synchronized
    override fun findDirectConversation(peerAci: String): ConversationRow? = conversations.values
        .firstOrNull { it.kind == ConversationKind.Direct && it.peerAci == peerAci }

    @Synchronized
    override fun directConversation(
        peerAci: String,
        now: Long,
        request: Boolean,
    ): ConversationRow = findDirectConversation(peerAci)
        ?: ConversationRow(
            id = UUID.randomUUID().toString(),
            kind = ConversationKind.Direct,
            peerAci = peerAci,
            title = peerAci,
            lastMessageAt = now,
            request = request,
        ).also { conversations[it.id] = it }

    @Synchronized
    override fun insertMessage(
        row: MessageRow,
        incoming: Boolean,
        envelopeGuid: String?,
    ): Boolean {
        // Synchronized, so the guid and the row land together: the in-memory counterpart of the SQL transaction.
        envelopeGuid?.let { recordProcessed(it, row.receivedAt ?: row.sentAt, quarantined = false) }
        val duplicate =
            rows.values.any {
                it.conversationId == row.conversationId &&
                    it.senderAci == row.senderAci &&
                    it.sentAt == row.sentAt &&
                    it.kind == row.kind
            }
        if (duplicate || row.id in rows) return false
        rows[row.id] = row
        val conversation = conversations[row.conversationId]
        if (conversation != null && row.kind in PREVIEW_KINDS) {
            conversations[conversation.id] =
                conversation.copy(
                    previewKind = PreviewKind.Text.sql,
                    previewText = row.body ?: MessageKind.UNSUPPORTED_TEXT,
                    previewMeta = null,
                    lastMessageAt = maxOf(conversation.lastMessageAt ?: row.sentAt, row.sentAt),
                    unreadCount = conversation.unreadCount + if (incoming) 1 else 0,
                )
        }
        return true
    }

    @Synchronized
    override fun message(id: String): MessageRow? = rows[id]

    @Synchronized
    override fun messages(conversationId: String): List<MessageRow> = rows.values
        .filter { it.conversationId == conversationId }
        .sortedBy { it.sentAt }

    @Synchronized
    override fun latestMessages(
        conversationId: String,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        return messages(conversationId).takeLast(limit)
    }

    @Synchronized
    override fun advanceStatus(
        id: String,
        target: MessageStatus,
    ): MessageStatus? {
        val row = rows[id] ?: return null
        val next = row.status?.advance(target) ?: target
        rows[id] = row.copy(status = next)
        return next
    }

    @Synchronized
    override fun advanceStatus(
        conversationId: String,
        senderAci: String,
        sentAts: Collection<Long>,
        target: MessageStatus,
    ): Int {
        var changed = 0
        rows.values
            .filter { it.conversationId == conversationId && it.senderAci == senderAci && it.sentAt in sentAts }
            .forEach { row ->
                val next = row.status?.advance(target) ?: target
                if (next != row.status) {
                    rows[row.id] = row.copy(status = next)
                    changed++
                }
            }
        return changed
    }

    @Synchronized
    override fun retryFailed(id: String): Boolean {
        val row = rows[id]?.takeIf { it.status == MessageStatus.Failed } ?: return false
        rows[id] = row.copy(status = MessageStatus.Sending)
        return true
    }

    @Synchronized
    override fun markIncomingRead(
        conversationId: String,
        peerAci: String,
    ): List<Long> {
        val unread =
            messages(conversationId).filter { it.senderAci == peerAci && it.status == MessageStatus.Delivered }
        unread.forEach { rows[it.id] = it.copy(status = MessageStatus.Read) }
        conversations[conversationId]?.let { conversations[conversationId] = it.copy(unreadCount = 0) }
        return unread.map { it.sentAt }
    }

    @Synchronized
    override fun setExpireTimer(
        conversationId: String,
        seconds: Int,
    ) {
        conversations[conversationId]?.let { conversations[conversationId] = it.copy(expireTimerSeconds = seconds) }
    }

    @Synchronized
    override fun putOutbox(entry: OutboxEntry) {
        outboxRows[entry.messageId] = entry
    }

    @Synchronized
    override fun outbox(messageId: String): OutboxEntry? = outboxRows[messageId]

    @Synchronized
    override fun dueOutbox(now: Long): List<OutboxEntry> = outboxRows.values
        .filter { it.nextAttemptAt <= now }
        .sortedWith(compareBy({ it.nextAttemptAt }, { it.messageId }))

    @Synchronized
    override fun nextOutboxAttemptAt(): Long? = outboxRows.values.minOfOrNull { it.nextAttemptAt }

    @Synchronized
    override fun removeOutbox(messageId: String) {
        outboxRows.remove(messageId)
    }

    @Synchronized
    override fun isProcessed(guid: String): Boolean = guid in processed

    @Synchronized
    override fun recordProcessed(
        guid: String,
        processedAt: Long,
        quarantined: Boolean,
    ) {
        processed.putIfAbsent(guid, Processed(processedAt, quarantined))
    }

    @Synchronized
    override fun isQuarantined(guid: String): Boolean = processed[guid]?.quarantined == true

    @Synchronized
    override fun pruneProcessedBefore(cutoff: Long): Int {
        val old = processed.filterValues { it.at < cutoff }.keys
        old.forEach { processed.remove(it) }
        return old.size
    }

    /** One processed_envelopes row. */
    private class Processed(
        val at: Long,
        val quarantined: Boolean,
    )

    private companion object {
        /** Kinds that become the conversation's preview line. */
        val PREVIEW_KINDS = setOf(MessageKind.Text, MessageKind.Unsupported)
    }
}
