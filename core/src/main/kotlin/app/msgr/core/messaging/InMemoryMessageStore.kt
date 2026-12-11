package app.msgr.core.messaging

import app.msgr.core.calls.CallHistoryEntry
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.MessagePreview
import app.msgr.core.chatlist.MessagePreviewLine
import app.msgr.core.content.Quote
import app.msgr.core.profile.ContactTitle
import java.util.UUID

/**
 * [MessageStore] in memory: the store the :core messaging tests run against, held equal to msgr.db's MessageDao by
 * the shared contract. Every call is synchronized, so it is safe to share between test threads.
 *
 * [defaultTimerSeconds] is default_timer_s (MSGR-5.2-ANDROID): the timer a newly created conversation starts with,
 * read at creation — the in-memory twin of MessageDao reading msgr.db's settings table.
 */
// detekt TooManyFunctions: it implements the MessageStore seam, which is one interface on purpose.
@Suppress("TooManyFunctions")
class InMemoryMessageStore(
    private val defaultTimerSeconds: () -> Int = { 0 },
) : MessageStore,
    StoryQuoteExcerpts {
    private val conversations = LinkedHashMap<String, ConversationRow>()
    private val rows = LinkedHashMap<String, MessageRow>()
    private val outboxRows = HashMap<String, OutboxEntry>()
    private val processed = HashMap<String, Processed>()
    private val reactionRows = LinkedHashMap<Pair<String, String>, String>()
    private val editRows = mutableListOf<MessageEdit>()
    private val pinRows = LinkedHashMap<Pair<String, String>, Long>()
    private val reportRows = mutableListOf<Pair<String, Long>>()
    private val backupMedia = HashMap<String, Long>()

    /** Inserts or replaces [row] (tests seed conversations with it). */
    @Synchronized
    fun putConversation(row: ConversationRow) {
        conversations[row.id] = row
    }

    /**
     * MSGR-33.13-ANDROID: removes conversation [id] and any pin still filed under it (InMemoryGroupStore's wipe, after
     * [deleteMessages] took its rows); true when the conversation existed.
     */
    @Synchronized
    fun removeConversation(id: String): Boolean {
        pinRows.keys.removeAll { it.first == id }
        return conversations.remove(id) != null
    }

    @Synchronized
    override fun conversation(id: String): ConversationRow? = conversations[id]?.withLastStatus()

    /**
     * [this] with [ConversationRow.lastStatus] read from its newest message (sent_at, then the later insert first:
     * MessageDao's `ORDER BY sent_at DESC, rowid DESC`), so a status change shows without a conversation write.
     */
    private fun ConversationRow.withLastStatus(): ConversationRow {
        val newest = rows.values.filter { it.conversationId == id }.sortedBy { it.sentAt }.lastOrNull()
        return copy(lastStatus = newest?.status)
    }

    @Synchronized
    override fun findDirectConversation(peerAci: String): ConversationRow? = conversations.values
        .firstOrNull { it.kind == ConversationKind.Direct && it.peerAci == peerAci }
        ?.withLastStatus()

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
            // MSGR-18.4-ANDROID: like MessageDao, an account nothing is known about is "Unknown" — never its aci.
            title = ContactTitle.UNKNOWN,
            lastMessageAt = now,
            request = request,
            expireTimerSeconds = ExpiryRules.timerOf(defaultTimerSeconds()),
        ).also { conversations[it.id] = it }

    // detekt ReturnCount: refused duplicates and preview-less rows each end early; the in-memory twin of MessageDao.
    @Suppress("ReturnCount")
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
        val conversation = conversations[row.conversationId] ?: return true
        val preview = MessagePreview.of(row, if (incoming) conversation.title else null) ?: return true
        conversations[conversation.id] =
            conversation.copy(
                previewKind = preview.kind.sql,
                previewText = preview.text,
                previewMeta = preview.metaJson,
                lastMessageAt = maxOf(conversation.lastMessageAt ?: row.sentAt, row.sentAt),
                unreadCount = conversation.unreadCount + if (incoming) 1 else 0,
            )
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
    override fun callHistory(limit: Int): List<CallHistoryEntry> {
        require(limit > 0) { "limit must be positive, was $limit" }
        // Newest first: sentAt, then the later insert first — MessageDao's ORDER BY sent_at DESC, rowid DESC.
        return rows.values
            .filter { it.kind == MessageKind.Call }
            .reversed()
            .sortedByDescending { it.sentAt }
            .mapNotNull { row -> conversations[row.conversationId]?.let { CallHistoryEntry(row, it) } }
            .take(limit)
    }

    @Synchronized
    override fun olderMessages(
        conversationId: String,
        skip: Int,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        require(skip >= 0) { "skip must not be negative, was $skip" }
        return messages(conversationId).dropLast(skip).takeLast(limit)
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
        now: Long,
    ): List<Long> = markUnreadRead(conversationId, now) { it == peerAci }

    @Synchronized
    override fun markConversationRead(
        conversationId: String,
        selfAci: String,
        now: Long,
    ): List<Long> = markUnreadRead(conversationId, now) { it != selfAci }

    private fun markUnreadRead(
        conversationId: String,
        now: Long,
        fromSender: (String) -> Boolean,
    ): List<Long> {
        val unread =
            messages(conversationId).filter { fromSender(it.senderAci) && it.status == MessageStatus.Delivered }
        unread.forEach { rows[it.id] = ExpiryRules.onRead(it, now).copy(status = MessageStatus.Read) }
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
    override fun scrubExcerpts(expiredBy: Long?): Int {
        val due =
            rows.values.filter { row ->
                val quote = row.storyQuote ?: return@filter false
                val expiresAt = quote.expiresAt
                quote.excerpt != null && (expiredBy == null || (expiresAt != null && expiresAt <= expiredBy))
            }
        due.forEach { rows[it.id] = it.copy(storyQuote = it.storyQuote?.copy(excerpt = null)) }
        return due.size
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

    // detekt ReturnCount: two guard clauses (no row, no such attachment), then the update.
    @Suppress("ReturnCount")
    @Synchronized
    override fun setAttachmentState(
        messageId: String,
        index: Int,
        state: AttachmentState,
    ): Boolean {
        val row = rows[messageId] ?: return false
        if (row.attachments.none { it.index == index }) return false
        val updated = row.attachments.map { if (it.index == index) it.copy(state = state) else it }
        rows[messageId] = row.copy(attachments = updated)
        return true
    }

    @Synchronized
    override fun pendingDownloads(): List<MessageRow> = rows.values
        .filter { row -> row.attachments.any { it.state == AttachmentState.Pending } }
        .sortedBy { it.sentAt }

    @Synchronized
    override fun earliestExpireAt(): Long? = rows.values.mapNotNull { it.expireAt }.minOrNull()

    @Synchronized
    override fun expiredMessages(
        now: Long,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        return rows.values
            .filter { row -> row.expireAt.let { it != null && it <= now } }
            .sortedWith(compareBy({ it.expireAt }, { it.sentAt }))
            .take(limit)
    }

    @Synchronized
    override fun deleteMessages(ids: Collection<String>): Int {
        val gone = ids.distinct().mapNotNull { id -> rows.remove(id)?.also { outboxRows.remove(id) } }
        val goneIds = gone.map { it.id }.toSet()
        reactionRows.keys.removeAll { it.first in goneIds }
        editRows.removeAll { it.messageId in goneIds }
        pinRows.keys.removeAll { it.second in goneIds }
        // MSGR-11.26-ANDROID: a reply's copy of a deleted message's text goes with it, as in MessageDao.
        gone.forEach { dead ->
            rows.values
                .filter { it.conversationId == dead.conversationId && it.quote?.quotes(dead) == true }
                .forEach { reply -> rows[reply.id] = reply.copy(quote = reply.quote?.copy(text = "")) }
        }
        return gone.size
    }

    private fun Quote.quotes(row: MessageRow): Boolean = authorAci == row.senderAci && timestamp == row.sentAt

    @Synchronized
    override fun setPreview(
        conversationId: String,
        preview: MessagePreviewLine?,
    ) {
        val conversation = conversations[conversationId] ?: return
        conversations[conversationId] =
            conversation.copy(
                previewKind = preview?.kind?.sql,
                previewText = preview?.text,
                previewMeta = preview?.metaJson,
            )
    }

    @Synchronized
    override fun setPreviews(previews: Map<String, MessagePreviewLine?>) {
        previews.forEach { (conversationId, preview) -> setPreview(conversationId, preview) }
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

    @Synchronized
    override fun findMessage(
        conversationId: String,
        senderAci: String,
        sentAt: Long,
    ): MessageRow? = rows.values.firstOrNull {
        it.conversationId == conversationId &&
            it.senderAci == senderAci &&
            it.sentAt == sentAt &&
            it.kind in MessageActionStore.TARGET_KINDS
    }

    @Synchronized
    override fun putReaction(
        messageId: String,
        authorAci: String,
        emoji: String,
    ) {
        reactionRows[messageId to authorAci] = emoji
    }

    @Synchronized
    override fun removeReaction(
        messageId: String,
        authorAci: String,
    ): Boolean = reactionRows.remove(messageId to authorAci) != null

    @Synchronized
    override fun reactions(messageIds: Collection<String>): Map<String, List<StoredReaction>> = reactionRows.entries
        .filter { it.key.first in messageIds }
        .map { StoredReaction(it.key.first, it.key.second, it.value) }
        .sortedBy { it.authorAci }
        .groupBy { it.messageId }

    @Synchronized
    override fun applyEdit(
        messageId: String,
        body: String,
        editedAt: Long,
    ): Boolean {
        val row = rows[messageId] ?: return false
        editRows += MessageEdit(messageId, row.body, editedAt)
        rows[messageId] = row.copy(body = body, editedAt = editedAt)
        return true
    }

    @Synchronized
    override fun edits(messageId: String): List<MessageEdit> = editRows
        .filter { it.messageId == messageId }
        .sortedBy { it.replacedAt }

    @Synchronized
    override fun putPin(
        conversationId: String,
        messageId: String,
        pinnedAt: Long,
    ) {
        pinRows.putIfAbsent(conversationId to messageId, pinnedAt)
    }

    @Synchronized
    override fun removePin(
        conversationId: String,
        messageId: String,
    ): Boolean = pinRows.remove(conversationId to messageId) != null

    @Synchronized
    override fun pins(conversationId: String): List<StoredPin> = pinRows.entries
        .filter { it.key.first == conversationId }
        .map { StoredPin(conversationId, it.key.second, it.value) }
        .sortedWith(compareBy({ it.pinnedAt }, { it.messageId }))

    @Synchronized
    override fun setRequest(
        conversationId: String,
        request: Boolean,
    ) {
        conversations[conversationId]?.let { conversations[conversationId] = it.copy(request = request) }
    }

    @Synchronized
    override fun setBlocked(
        peerAci: String,
        blocked: Boolean,
        now: Long,
    ) {
        val existing = findDirectConversation(peerAci)
        if (existing == null && !blocked) return
        val conversation = existing ?: directConversation(peerAci, now, request = true)
        conversations[conversation.id] = conversation.copy(blocked = blocked)
    }

    @Synchronized
    override fun blockedConversations(): List<ConversationRow> = conversations.values
        .filter { it.blocked }
        .sortedByDescending { it.lastMessageAt ?: 0L }

    @Synchronized
    override fun insertReport(
        aci: String,
        reportedAt: Long,
    ) {
        reportRows += aci to reportedAt
    }

    @Synchronized
    override fun reports(aci: String): List<Long> = reportRows
        .filter { it.first == aci }
        .map { it.second }
        .sortedDescending()

    @Synchronized
    override fun allConversations(): List<ConversationRow> = conversations.values.map { it.withLastStatus() }

    @Synchronized
    override fun conversationsPage(after: Long, limit: Int): List<ConversationScanRow> {
        require(limit > 0)
        return conversations.values.asSequence().withIndex()
            .filter { it.index.toLong() + 1 > after }.take(limit)
            .map { ConversationScanRow(it.index.toLong() + 1, it.value) }.toList()
    }

    @Synchronized
    override fun reactionsPage(messageId: String, afterAuthor: String?, limit: Int): List<StoredReaction> {
        require(limit > 0)
        val candidates = reactionRows.entries.asSequence()
            .filter { it.key.first == messageId && (afterAuthor == null || it.key.second > afterAuthor) }
        return backupPage(candidates, limit, compareBy { it.key.second })
            .map { StoredReaction(it.key.first, it.key.second, it.value) }
    }

    @Synchronized
    override fun pinsPage(conversationId: String, after: PinCursor?, limit: Int): List<StoredPin> {
        val candidates = pinRows.entries.asSequence()
            .filter { it.key.first == conversationId }
            .filter {
                after == null ||
                    it.value > after.pinnedAt ||
                    (it.value == after.pinnedAt && it.key.second > after.messageId)
            }
        return backupPage(candidates, limit, compareBy({ it.value }, { it.key.second }))
            .map { StoredPin(it.key.first, it.key.second, it.value) }
    }

    @Synchronized
    override fun messagesPage(
        conversationId: String,
        after: MessageCursor?,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        val candidates = rows.values.asSequence()
            .filter { it.conversationId == conversationId }
            .filter { after == null || it.sentAt > after.sentAt || (it.sentAt == after.sentAt && it.id > after.id) }
        return backupPage(candidates, limit, compareBy<MessageRow>({ it.sentAt }, { it.id }))
    }

    @Synchronized
    override fun importBackupStream(fill: (BackupImportSink) -> Boolean): Boolean {
        // Synchronized, so the whole import lands at once: the in-memory counterpart of MessageDao's one transaction.
        // The store holds no conversation or message here, so a rollback empties those again.
        if (conversations.isNotEmpty() || rows.isNotEmpty()) return false
        val reactionsBefore = LinkedHashMap(reactionRows)
        val pinsBefore = LinkedHashMap(pinRows)
        var committed = false
        try {
            committed = fill(ImportSink())
        } finally {
            if (!committed) {
                conversations.clear()
                rows.clear()
                reactionRows.clear()
                reactionRows.putAll(reactionsBefore)
                pinRows.clear()
                pinRows.putAll(pinsBefore)
            }
        }
        return committed
    }

    /** [importBackupStream]'s raw writes, under the store's lock. */
    private inner class ImportSink : BackupImportSink {
        override fun conversation(id: String): ConversationRow? = conversations[id]

        override fun conversationCount(): Int = conversations.size

        override fun conversation(row: ConversationRow) {
            conversations[row.id] = row
        }

        override fun message(row: MessageRow) {
            rows[row.id] = row
        }

        override fun findMessage(
            conversationId: String,
            senderAci: String,
            sentAt: Long,
        ): MessageRow? = this@InMemoryMessageStore.findMessage(conversationId, senderAci, sentAt)

        override fun reaction(reaction: StoredReaction) {
            reactionRows[reaction.messageId to reaction.authorAci] = reaction.emoji
        }

        override fun pin(pin: StoredPin) {
            pinRows.putIfAbsent(pin.conversationId to pin.messageId, pin.pinnedAt)
        }
    }

    @Synchronized
    override fun isMediaBackedUp(attachmentId: String): Boolean = attachmentId in backupMedia

    @Synchronized
    override fun markMediaBackedUp(
        attachmentId: String,
        uploadedAt: Long,
    ) {
        backupMedia.putIfAbsent(attachmentId, uploadedAt)
    }

    @Synchronized
    override fun clearMediaBackups() {
        backupMedia.clear()
    }

    /** One processed_envelopes row. */
    private class Processed(
        val at: Long,
        val quarantined: Boolean,
    )
}
