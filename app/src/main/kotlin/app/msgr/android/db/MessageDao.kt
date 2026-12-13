package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.android.db.MessageSql.DELETE_STEPS
import app.msgr.android.db.MessageSql.FIND_TARGET
import app.msgr.android.db.MessageSql.IN_CHUNK
import app.msgr.android.db.MessageSql.SELECT_MESSAGES
import app.msgr.android.db.MessageSql.SELECT_OUTBOX
import app.msgr.android.db.MessageSql.TARGET_KINDS
import app.msgr.android.db.MessageSql.toMessage
import app.msgr.android.db.MessageSql.toOutbox
import app.msgr.core.calls.CallHistoryEntry
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.MessagePreview
import app.msgr.core.chatlist.MessagePreviewLine
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.BackupImportSink
import app.msgr.core.messaging.ConversationScanRow
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.MessageCursor
import app.msgr.core.messaging.MessageEdit
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.OutboxEntry
import app.msgr.core.messaging.PinCursor
import app.msgr.core.messaging.StoredPin
import app.msgr.core.messaging.StoredReaction
import app.msgr.core.messaging.StoryQuoteExcerpts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * msgr.db's messages and outbox tables (migration 0004, MSGR-3.6-ANDROID), processed_envelopes (0005,
 * MSGR-3.7-ANDROID), attachments (0006, MSGR-5.4-ANDROID, through [AttachmentRows]), the disappearing-message
 * columns (0009, MSGR-5.2-ANDROID: read_at, the per-row timer, backup_excluded) and reactions, edits, pins and
 * reports (0010, MSGR-5.6-ANDROID, through [ActionRows]), and the secure-backup reads, restore write and backup_media
 * (0011, MSGR-9.2-ANDROID), and link previews (0013, MSGR-5.12-ANDROID, through [PreviewRows]; the thumbnail is an
 * attachments row) as :core's [MessageStore], so the sender, receiver, outbox
 * and expiry rules run unchanged over SQLCipher; held equal to the in-memory store by MessageStoreContractTest and
 * MessageExpiryContractTest (androidTest SqlMessageStoreContractTest, SqlMessageExpiryContractTest).
 *
 * The [MessageStore] calls are BLOCKING and must run on [MsgrDb.dispatcher], the one writer — :app's Messaging wraps
 * this class so every call from the protocol code hops there. Conversation changes (preview, unread count, timer) go
 * through [conversations], which stays the only writer of that table and re-emits its own Flows. Every write here
 * bumps [version], so [observeMessages] re-queries; a bulk status change (a receipt, marking read) is one transaction
 * and one bump (MSGR-11.18-ANDROID). Like ConversationDao, nothing else may write these tables.
 */
// detekt TooManyFunctions: it implements the MessageStore seam, which is one interface on purpose.
@Suppress("TooManyFunctions")
class MessageDao internal constructor(
    private val sql: SupportSQLiteDatabase,
    private val conversations: ConversationDao,
) : MessageStore,
    StoryQuoteExcerpts {
    private val version = MutableStateFlow(0L)
    private val attachments = AttachmentRows(sql)
    private val actions = ActionRows(sql)
    private val previews = PreviewRows(sql)
    private val storyQuotes = StoryQuoteRows(sql)

    /**
     * Bumped on every write to these tables (MSGR-5.8-ANDROID): a reader that must follow ONE message wherever it sits
     * — the open image viewer, whose photo may be older than the conversation's loaded window — re-reads on each bump
     * rather than on the window, which comes back equal when the change lies outside it.
     */
    internal val changes: StateFlow<Long> = version.asStateFlow()

    /**
     * The newest [limit] messages of [conversationId], oldest first, re-emitted after every write (the conversation
     * screen). Bounded (MSGR-11.18-ANDROID): each re-query reads at most [limit] rows, never the whole history; the
     * screen asks for a larger [limit] as the user scrolls back.
     */
    fun observeMessages(
        conversationId: String,
        limit: Int,
    ): Flow<List<MessageRow>> {
        require(limit > 0) { "limit must be positive, was $limit" }
        return version.map { withContext(MsgrDb.dispatcher) { latestMessages(conversationId, limit) } }
    }

    /**
     * The reactions on the newest [limit] messages of [conversationId] and its pins with their messages
     * (MSGR-5.6-ANDROID), re-emitted after every write, like [observeMessages].
     */
    fun observeExtras(
        conversationId: String,
        limit: Int,
    ): Flow<ConversationExtras> {
        require(limit > 0) { "limit must be positive, was $limit" }
        return version.map {
            withContext(MsgrDb.dispatcher) {
                val ids = latestMessages(conversationId, limit).map { row -> row.id }
                val pins = pins(conversationId)
                ConversationExtras(reactions(ids), pins, pins.mapNotNull { pin -> message(pin.messageId) })
            }
        }
    }

    override fun conversation(id: String): ConversationRow? = conversations.conversationNow(id)

    override fun findDirectConversation(peerAci: String): ConversationRow? = conversations.findDirectNow(peerAci)

    override fun directConversation(
        peerAci: String,
        now: Long,
        request: Boolean,
    ): ConversationRow = conversations.directConversationNow(peerAci, now, request)

    override fun insertMessage(
        row: MessageRow,
        incoming: Boolean,
        envelopeGuid: String?,
    ): Boolean {
        // MSGR-3.7-ANDROID: the envelope's guid and its row commit together, so no crash leaves a stored message
        // whose envelope would be decrypted again; a refused duplicate still records the guid. MSGR-5.4-ANDROID: the
        // row's attachments commit in the same transaction.
        sql.beginTransaction()
        try {
            envelopeGuid?.let { recordProcessed(it, row.receivedAt ?: row.sentAt, quarantined = false) }
            val inserted = insertRow(row, incoming)
            sql.setTransactionSuccessful()
            return inserted
        } finally {
            sql.endTransaction()
        }
    }

    override fun isProcessed(guid: String): Boolean = sql
        .query("SELECT 1 FROM processed_envelopes WHERE guid = ? LIMIT 1", arrayOf<Any?>(guid))
        .use { it.moveToFirst() }

    override fun recordProcessed(
        guid: String,
        processedAt: Long,
        quarantined: Boolean,
    ) {
        sql.execSQL(
            "INSERT OR IGNORE INTO processed_envelopes (guid, processed_at, quarantined) VALUES (?, ?, ?)",
            arrayOf<Any?>(guid, processedAt, if (quarantined) 1 else 0),
        )
    }

    override fun isQuarantined(guid: String): Boolean = sql
        .query("SELECT quarantined FROM processed_envelopes WHERE guid = ?", arrayOf<Any?>(guid))
        .use { it.moveToFirst() && it.getInt(0) == 1 }

    override fun pruneProcessedBefore(cutoff: Long): Int {
        val count =
            sql
                .query("SELECT COUNT(*) FROM processed_envelopes WHERE processed_at < ?", arrayOf<Any?>(cutoff))
                .use { if (it.moveToFirst()) it.getInt(0) else 0 }
        sql.execSQL("DELETE FROM processed_envelopes WHERE processed_at < ?", arrayOf<Any?>(cutoff))
        return count
    }

    private fun insertRow(
        row: MessageRow,
        incoming: Boolean,
    ): Boolean {
        val duplicate =
            sql
                .query(
                    """SELECT 1 FROM messages WHERE id = ? OR
                        (conversation_id = ? AND sender_aci = ? AND sent_at = ? AND kind = ?) LIMIT 1""",
                    arrayOf<Any?>(row.id, row.conversationId, row.senderAci, row.sentAt, row.kind.sql),
                ).use { it.moveToFirst() }
        if (duplicate) return false
        writeRow(row)
        val sender = if (incoming) conversations.conversationNow(row.conversationId)?.title else null
        val preview = MessagePreview.of(row, sender)
        if (preview != null) conversations.recordMessageNow(row.conversationId, preview, row.sentAt, incoming)
        return true
    }

    /** The row and its attachments, exactly as given; the caller owns previews, unread counts and the transaction. */
    private fun writeRow(row: MessageRow) {
        sql.execSQL(
            """INSERT INTO messages (id, conversation_id, sender_aci, sent_at, received_at, body, status,
                quote_author_aci, quote_sent_at, quote_text, edited_at, expire_at, kind, read_at, expire_timer_seconds,
                backup_excluded)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            arrayOf<Any?>(
                row.id,
                row.conversationId,
                row.senderAci,
                row.sentAt,
                row.receivedAt,
                row.body,
                row.status?.sql,
                row.quote?.authorAci,
                row.quote?.timestamp,
                row.quote?.text,
                row.editedAt,
                row.expireAt,
                row.kind.sql,
                row.readAt,
                row.expireTimerSeconds,
                if (row.backupExcluded) 1 else 0,
            ),
        )
        attachments.insert(row.id, row.attachments)
        previews.insert(row.id, row.linkPreview)
        storyQuotes.insert(row.id, row.storyQuote)
        changed()
    }

    /**
     * [rows] with their attachments, link previews (MSGR-5.12-ANDROID) and story quotes (MSGR-23.5-ANDROID), read for
     * those rows only.
     */
    private fun withChildren(rows: List<MessageRow>): List<MessageRow> {
        val ids = rows.map { it.id }
        val byMessage = attachments.ofMessages(ids)
        val linkPreviews = previews.ofMessages(ids)
        val quotes = storyQuotes.ofMessages(ids)
        return rows.map {
            it.copy(
                attachments = byMessage[it.id].orEmpty(),
                linkPreview = linkPreviews[it.id],
                storyQuote = quotes[it.id],
            )
        }
    }

    override fun pinsPage(
        conversationId: String,
        after: PinCursor?,
        limit: Int,
    ): List<StoredPin> = actions.pinsPage(conversationId, after, limit)

    override fun allConversations(): List<ConversationRow> = conversations.allNow()

    override fun conversationsPage(
        after: Long,
        limit: Int,
    ): List<ConversationScanRow> = conversations.pageNow(after, limit)

    override fun reactionsPage(
        messageId: String,
        afterAuthor: String?,
        limit: Int,
    ): List<StoredReaction> = actions.reactionsPage(messageId, afterAuthor, limit)

    override fun messagesPage(
        conversationId: String,
        after: MessageCursor?,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        // MSGR-11.28-ANDROID: keyset paging, so each archive-scan call reads at most [limit] rows (and only their
        // attachments), never the conversation's whole history.
        val (where, args) =
            if (after == null) {
                "conversation_id = ?" to listOf<Any?>(conversationId, limit)
            } else {
                "conversation_id = ? AND (sent_at > ? OR (sent_at = ? AND id > ?))" to
                    listOf<Any?>(conversationId, after.sentAt, after.sentAt, after.id, limit)
            }
        val rows =
            sql
                .query("$SELECT_MESSAGES WHERE $where ORDER BY sent_at, id LIMIT ?", args.toTypedArray())
                .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } }
        return withChildren(rows)
    }

    override fun importBackupStream(fill: (BackupImportSink) -> Boolean): Boolean {
        // MSGR-9.2-ANDROID: the whole restore is ONE transaction, and only into a store holding nothing yet, so a
        // restore either lands completely before the chat list opens or leaves msgr.db as it was. MSGR-11.28-ANDROID:
        // the rows arrive one at a time from [fill] as the archive is read; a false or a throw rolls everything back.
        var imported = false
        sql.beginTransaction()
        try {
            val empty =
                conversations.isEmptyNow() && sql.query("SELECT 1 FROM messages LIMIT 1").use { !it.moveToFirst() }
            if (empty && fill(MessageImportSink(sql, conversations, actions, ::writeRow, ::findMessage))) {
                sql.setTransactionSuccessful()
                imported = true
            }
        } finally {
            sql.endTransaction()
        }
        if (imported) changed()
        return imported
    }

    override fun isMediaBackedUp(attachmentId: String): Boolean = actions.isMediaBackedUp(attachmentId)

    override fun markMediaBackedUp(
        attachmentId: String,
        uploadedAt: Long,
    ) = actions.markMediaBackedUp(attachmentId, uploadedAt)

    override fun clearMediaBackups() = actions.clearMediaBackups()

    override fun message(id: String): MessageRow? = sql
        .query("$SELECT_MESSAGES WHERE id = ?", arrayOf<Any?>(id))
        .use { if (it.moveToFirst()) it.toMessage() else null }
        ?.let { withChildren(listOf(it)).single() }

    override fun messages(conversationId: String): List<MessageRow> = withChildren(
        sql
            .query("$SELECT_MESSAGES WHERE conversation_id = ? ORDER BY sent_at, rowid", arrayOf<Any?>(conversationId))
            .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } },
    )

    override fun setAttachmentState(
        messageId: String,
        index: Int,
        state: AttachmentState,
    ): Boolean = attachments.setState(messageId, index, state).also { if (it) changed() }

    override fun pendingDownloads(): List<MessageRow> = attachments
        .pendingMessageIds()
        .mapNotNull { message(it) }
        .sortedBy { it.sentAt }

    override fun latestMessages(
        conversationId: String,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        // Newest first under LIMIT (messages_by_conversation serves it), then flipped back to oldest first.
        val rows =
            sql
                .query(
                    "$SELECT_MESSAGES WHERE conversation_id = ? ORDER BY sent_at DESC, rowid DESC LIMIT ?",
                    arrayOf<Any?>(conversationId, limit),
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } }
        // Only the window's attachments are read (MSGR-5.4-ANDROID) — the screen needs their state to open them.
        return withChildren(rows).asReversed()
    }

    override fun callHistory(limit: Int): List<CallHistoryEntry> {
        require(limit > 0) { "limit must be positive, was $limit" }
        val rows =
            sql
                .query(
                    "$SELECT_MESSAGES WHERE kind = ? ORDER BY sent_at DESC, rowid DESC LIMIT ?",
                    arrayOf<Any?>(MessageKind.Call.sql, limit),
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } }
        // One batched conversations read for the whole page (MSGR-11.45-ANDROID), not one query per row; a row whose
        // conversation is gone is still dropped, and the order is the rows' own.
        val byId = conversations.conversationsNow(rows.map { it.conversationId })
        return rows.mapNotNull { row -> byId[row.conversationId]?.let { CallHistoryEntry(row, it) } }
    }

    /**
     * [callHistory], re-read after every write here and to the conversations (MSGR-8.7-ANDROID): a new call row, and a
     * contact's resolved name retitling its conversation, both reach the Calls tab.
     */
    fun observeCallHistory(limit: Int): Flow<List<CallHistoryEntry>> {
        require(limit > 0) { "limit must be positive, was $limit" }
        return combine(version, conversations.writes) { _, _ -> }
            .map { withContext(MsgrDb.dispatcher) { callHistory(limit) } }
    }

    override fun olderMessages(
        conversationId: String,
        skip: Int,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        require(skip >= 0) { "skip must not be negative, was $skip" }
        // latestMessages' query one page further back (MSGR-11.26-ANDROID): at most [limit] rows read per call.
        val rows =
            sql
                .query(
                    "$SELECT_MESSAGES WHERE conversation_id = ? ORDER BY sent_at DESC, rowid DESC LIMIT ? OFFSET ?",
                    arrayOf<Any?>(conversationId, limit, skip),
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } }
        return withChildren(rows).asReversed()
    }

    override fun advanceStatus(
        id: String,
        target: MessageStatus,
    ): MessageStatus? {
        val row = message(id) ?: return null
        val next = row.status?.advance(target) ?: target
        if (next != row.status) setStatus(id, next, row.status)
        return next
    }

    override fun advanceStatus(
        conversationId: String,
        senderAci: String,
        sentAts: Collection<Long>,
        target: MessageStatus,
    ): Int {
        // Only the named rows are read (MSGR-11.18-ANDROID), not the whole conversation; messages_by_conversation
        // serves the lookup. Chunked so a long receipt stays under SQLite's bound-parameter limit.
        val named = sentAts.distinct()
        if (named.isEmpty()) return 0
        val moves =
            named
                .chunked(IN_CHUNK)
                .flatMap { chunk ->
                    val marks = chunk.joinToString(",") { "?" }
                    sql
                        .query(
                            "$SELECT_MESSAGES WHERE conversation_id = ? AND sender_aci = ? AND sent_at IN ($marks)",
                            (listOf<Any?>(conversationId, senderAci) + chunk).toTypedArray(),
                        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } }
                }.mapNotNull { row ->
                    val next = row.status?.advance(target) ?: target
                    if (next != row.status) Triple(row.id, next, row.status) else null
                }
        moves.groupBy { it.second }.forEach { (status, group) ->
            setStatuses(group.map { it.first }, status, group.any { marksChatList(it.third, status) })
        }
        return moves.size
    }

    override fun retryFailed(id: String): Boolean {
        if (message(id)?.status != MessageStatus.Failed) return false
        setStatus(id, MessageStatus.Sending, MessageStatus.Failed)
        return true
    }

    override fun markIncomingRead(
        conversationId: String,
        peerAci: String,
        now: Long,
    ): List<Long> = markUnreadRead(conversationId, "sender_aci = ?", peerAci, now)

    // A group's unread rows come from many senders (MSGR-6.2-ANDROID): every row not this account's own.
    override fun markConversationRead(
        conversationId: String,
        selfAci: String,
        now: Long,
    ): List<Long> = markUnreadRead(conversationId, "sender_aci <> ?", selfAci, now)

    /** Marks the Delivered rows of [conversationId] matching [senderClause] over [senderAci] Read at [now]. */
    private fun markUnreadRead(
        conversationId: String,
        senderClause: String,
        senderAci: String,
        now: Long,
    ): List<Long> {
        // Only the unread rows are read, and they are marked in one transaction with one version bump
        // (MSGR-11.18-ANDROID). Each starts its own countdown from [now] by :core's rule (MSGR-5.2-ANDROID).
        val unread =
            sql
                .query(
                    """$SELECT_MESSAGES WHERE conversation_id = ? AND $senderClause AND status = ?
                        ORDER BY sent_at, rowid""",
                    arrayOf<Any?>(conversationId, senderAci, MessageStatus.Delivered.sql),
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } }
        if (unread.isNotEmpty()) {
            inTransaction {
                unread.map { ExpiryRules.onRead(it, now) }.forEach { row ->
                    sql.execSQL(
                        "UPDATE messages SET status = ?, read_at = ?, expire_at = ? WHERE id = ?",
                        arrayOf<Any?>(MessageStatus.Read.sql, row.readAt, row.expireAt, row.id),
                    )
                }
            }
            changed()
        }
        conversations.clearUnreadNow(conversationId)
        return unread.map { it.sentAt }
    }

    override fun earliestExpireAt(): Long? = sql
        .query("SELECT MIN(expire_at) FROM messages")
        .use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    override fun expiredMessages(
        now: Long,
        limit: Int,
    ): List<MessageRow> {
        require(limit > 0) { "limit must be positive, was $limit" }
        // LIMITed in expire_at order (MSGR-11.26-ANDROID), which messages_by_expiry serves: one batch at a time.
        val rows =
            sql
                .query(
                    "$SELECT_MESSAGES WHERE expire_at <= ? ORDER BY expire_at, sent_at, rowid LIMIT ?",
                    arrayOf<Any?>(now, limit),
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toMessage()) } }
        // Their attachments too (incl. a preview thumbnail): the expiry job deletes those files before the rows.
        return withChildren(rows)
    }

    override fun deleteMessages(ids: Collection<String>): Int {
        val named = ids.distinct()
        if (named.isEmpty()) return 0
        var deleted = 0
        inTransaction {
            // Compiled once per batch and rebound per id (MSGR-11.26-ANDROID), not recompiled for every row. The quote
            // scrub runs while the row it matches against still exists.
            val statements = DELETE_STEPS.map(sql::compileStatement)
            try {
                named.forEach { id ->
                    statements.forEachIndexed { index, statement ->
                        statement.bindString(1, id)
                        val rows = statement.executeUpdateDelete()
                        if (index == statements.lastIndex) deleted += rows
                    }
                }
            } finally {
                statements.forEach { it.close() }
            }
        }
        changed()
        return deleted
    }

    /** Every message of [conversationId] and its child rows, set-based ([MessageSql.DELETE_CONVERSATION_STEPS]). */
    fun deleteConversationMessages(conversationId: String): Int {
        var deleted = 0
        inTransaction {
            val statements = MessageSql.DELETE_CONVERSATION_STEPS.map(sql::compileStatement)
            try {
                statements.forEach { statement ->
                    statement.bindString(1, conversationId)
                    deleted = statement.executeUpdateDelete()
                }
            } finally {
                statements.forEach { it.close() }
            }
        }
        changed()
        return deleted
    }

    override fun setPreview(
        conversationId: String,
        preview: MessagePreviewLine?,
    ) = conversations.setPreviewNow(conversationId, preview)

    override fun setPreviews(previews: Map<String, MessagePreviewLine?>) = conversations.setPreviewsNow(previews)

    override fun setExpireTimer(
        conversationId: String,
        seconds: Int,
    ) = conversations.setExpireTimerNow(conversationId, seconds)

    /** MSGR-23.5-ANDROID: a quoted story's text goes with the story (StoryExpiry); one statement, one bump. */
    override fun scrubExcerpts(expiredBy: Long?): Int = storyQuotes.scrubExcerpts(expiredBy).also {
        if (it > 0) changed()
    }

    override fun putOutbox(entry: OutboxEntry) {
        sql.execSQL(
            "INSERT OR REPLACE INTO outbox (message_id, attempts, next_attempt_at) VALUES (?, ?, ?)",
            arrayOf<Any?>(entry.messageId, entry.attempts, entry.nextAttemptAt),
        )
    }

    override fun outbox(messageId: String): OutboxEntry? = sql
        .query("$SELECT_OUTBOX WHERE message_id = ?", arrayOf<Any?>(messageId))
        .use { if (it.moveToFirst()) it.toOutbox() else null }

    override fun dueOutbox(now: Long): List<OutboxEntry> = sql
        .query("$SELECT_OUTBOX WHERE next_attempt_at <= ? ORDER BY next_attempt_at, message_id", arrayOf<Any?>(now))
        .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toOutbox()) } }

    override fun nextOutboxAttemptAt(): Long? = sql
        .query("SELECT MIN(next_attempt_at) FROM outbox")
        .use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    override fun removeOutbox(messageId: String) {
        sql.execSQL("DELETE FROM outbox WHERE message_id = ?", arrayOf<Any?>(messageId))
    }

    override fun findMessage(
        conversationId: String,
        senderAci: String,
        sentAt: Long,
    ): MessageRow? {
        val args = (listOf<Any?>(conversationId, senderAci, sentAt) + TARGET_KINDS).toTypedArray()
        return sql
            .query(FIND_TARGET, args)
            .use { if (it.moveToFirst()) it.toMessage() else null }
            ?.let { withChildren(listOf(it)).single() }
    }

    override fun putReaction(
        messageId: String,
        authorAci: String,
        emoji: String,
    ) {
        actions.putReaction(messageId, authorAci, emoji)
        changed()
    }

    override fun removeReaction(
        messageId: String,
        authorAci: String,
    ): Boolean = actions.removeReaction(messageId, authorAci).also { if (it) changed() }

    override fun reactions(messageIds: Collection<String>) = actions.reactions(messageIds)

    override fun applyEdit(
        messageId: String,
        body: String,
        editedAt: Long,
    ): Boolean {
        val row = message(messageId) ?: return false
        // The old body and the new one commit together: an edit is never applied without its history.
        sql.beginTransaction()
        try {
            actions.archiveBody(messageId, row.body, editedAt)
            sql.execSQL(
                "UPDATE messages SET body = ?, edited_at = ? WHERE id = ?",
                arrayOf<Any?>(body, editedAt, messageId),
            )
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        changed()
        return true
    }

    override fun edits(messageId: String): List<MessageEdit> = actions.edits(messageId)

    override fun putPin(
        conversationId: String,
        messageId: String,
        pinnedAt: Long,
    ) {
        actions.putPin(conversationId, messageId, pinnedAt)
        changed()
    }

    override fun removePin(
        conversationId: String,
        messageId: String,
    ): Boolean = actions.removePin(conversationId, messageId).also { if (it) changed() }

    override fun pins(conversationId: String): List<StoredPin> = actions.pins(conversationId)

    override fun setRequest(
        conversationId: String,
        request: Boolean,
    ) = conversations.setRequestNow(conversationId, request)

    override fun setBlocked(
        peerAci: String,
        blocked: Boolean,
        now: Long,
    ) = conversations.setBlockedNow(peerAci, blocked, now)

    override fun blockedConversations(): List<ConversationRow> = conversations.blockedNow()

    override fun insertReport(
        aci: String,
        reportedAt: Long,
    ) = actions.insertReport(aci, reportedAt)

    override fun reports(aci: String): List<Long> = actions.reports(aci)

    private fun setStatus(
        id: String,
        status: MessageStatus,
        previous: MessageStatus?,
    ) {
        sql.execSQL("UPDATE messages SET status = ? WHERE id = ?", arrayOf<Any?>(status.sql, id))
        changed()
        if (marksChatList(previous, status)) conversations.notifyChanged()
    }

    /**
     * Sets every message of [ids] to [status] in ONE transaction with ONE version bump (MSGR-11.18-ANDROID), so a
     * receipt or a mark-read over N rows is one commit and one [observeMessages] re-query, not N. Empty: a no-op.
     */
    private fun setStatuses(
        ids: Collection<String>,
        status: MessageStatus,
        marksChanged: Boolean,
    ) {
        if (ids.isEmpty()) return
        inTransaction {
            ids.forEach { sql.execSQL("UPDATE messages SET status = ? WHERE id = ?", arrayOf<Any?>(status.sql, it)) }
        }
        changed()
        if (marksChanged) conversations.notifyChanged()
    }

    private fun inTransaction(block: () -> Unit) {
        sql.beginTransaction()
        try {
            block()
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
    }

    private fun changed() = version.update { it + 1 }
}
