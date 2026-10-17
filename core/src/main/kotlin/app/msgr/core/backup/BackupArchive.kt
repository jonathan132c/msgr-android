package app.msgr.core.backup

import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.MessagePreview
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.BackupImport
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.MessageCursor
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.PinCursor
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.messaging.StoredPin
import app.msgr.core.messaging.StoredReaction
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The secure-backup archive (MSGR-9.2-ANDROID; the format MSGR-9.3-IOS restores, docs/content-schema.md "Backup
 * archive"): gzip of UTF-8 JSON lines — the [BackupRecord.Header], then every conversation, every archived message,
 * their reactions and their pins ([BackupRecords]) — sealed with the chunked-AEAD contract ([AttachmentCipher],
 * unchanged) under archiveKey with a fresh random base nonce stored as the uploaded object's first 12 bytes.
 *
 * What is never archived: a message whose timer is under one day (backup_excluded, MSGR-5.2-ANDROID) and every
 * view-once message; system rows (timer changes, safety-number notices, unreadable documents), which the record shape
 * cannot say; and settings, sessions and pre-keys, which no record exists for — a restored device makes new ones.
 * Nor is the text of a quoted original that is not itself archived: such a quote keeps its timestamp and authorAci but
 * archives with empty text (MSGR-11.27-ANDROID).
 *
 * Pure JVM so the round trip is a unit test. Plaintext never touches disk. The working set is fixed cipher buffers
 * plus the largest individual record (MSGR-11.28-ANDROID, [BACKUP_MEMORY_BUDGET_BYTES]); [write] scans one page of
 * at most [BACKUP_PAGE_ROWS] messages at a time and streams each page's records through gzip and the chunked AEAD into
 * the caller's (temporary, ciphertext-only) file; a restore [authenticate]s the whole object, then [restore] reads it
 * back chunk by chunk and line by line, writing each row into the store's one import transaction as it is read. No
 * list of the archive's records or rows is ever built on either path. [records], [encode], [open], [read], [decode]
 * and [toImport] are the whole-in-memory forms, for tests.
 */
// detekt TooManyFunctions: one class owns both directions of the archive (rows → records → sealed bytes and back).
@Suppress("TooManyFunctions")
class BackupArchive(
    private val cipher: AttachmentCipher = AttachmentCipher(),
    private val newNonce: () -> ByteArray = AttachmentCipher::newNonce,
    private val buffers: BackupBuffers = BackupBuffers.Unaccounted,
) {
    /**
     * The archive's records for [store], whole, in a list — for a test, never the backup path ([write] over a
     * [BackupStoreAccess] streams the same records in the same order).
     */
    fun records(
        store: MessageStore,
        createdAt: Long,
        tier: BackupTier,
    ): List<BackupRecord> = buildList { forEachRecord(Direct(store), createdAt, tier) { add(it) } }

    /**
     * Each of the archive's records for [access]'s store, in archive order, handed to [emit] as it is read: the
     * header (at [createdAt], for [tier]), every conversation, then per conversation its archived messages and their
     * reactions page by page, then its pins. Each page is ONE short [BackupStoreAccess.withStore] of at most
     * [BACKUP_PAGE_ROWS] messages (MSGR-11.28-ANDROID), so only one page of rows is ever held.
     */
    fun forEachRecord(
        access: BackupStoreAccess,
        createdAt: Long,
        tier: BackupTier,
        emit: (BackupRecord) -> Unit,
    ) {
        emit(BackupRecord.Header(createdAt, tier))
        scanConversations(access) { conversation ->
            emit(conversationRecord(conversation))
            true
        }
        scanConversations(access) { conversation ->
            var after: MessageCursor? = null
            do {
                val rows = access.withStore { it.messagesPage(conversation.id, after, BACKUP_PAGE_ROWS) }
                rows.filter { isArchived(it) }.forEach { row ->
                    emit(access.withStore { messageRecord(row, it) })
                    var author: String? = null
                    do {
                        val reactions = access.withStore { it.reactionsPage(row.id, author, BACKUP_PAGE_ROWS) }
                        reactions.forEach { emit(reactionRecord(row, it)) }
                        author = reactions.lastOrNull()?.authorAci
                    } while (reactions.size == BACKUP_PAGE_ROWS)
                }
                after = nextPage(rows)
            } while (after != null)
            var pin: PinCursor? = null
            do {
                val pins = access.withStore { it.pinsPage(conversation.id, pin, BACKUP_PAGE_ROWS) }
                pins.forEach { item ->
                    val record = access.withStore { store ->
                        store.message(item.messageId)?.takeIf { it.conversationId == conversation.id && isArchived(it) }
                            ?.let { BackupRecord.Pin(conversation.id, it.sentAt, it.senderAci) }
                    }
                    if (record != null) emit(record)
                }
                pin = pins.lastOrNull()?.let { PinCursor(it.pinnedAt, it.messageId) }
            } while (pins.size == BACKUP_PAGE_ROWS)
            true
        }
    }

    /** Creation-order pages are released before any downstream encoding or network work. */
    private fun scanConversations(access: BackupStoreAccess, emit: (ConversationRow) -> Boolean): Boolean {
        var cursor = 0L
        do {
            val page = access.withStore { it.conversationsPage(cursor, BACKUP_PAGE_ROWS) }
            for (entry in page) {
                if (!emit(entry.row)) return false
                cursor = entry.cursor
            }
        } while (page.size == BACKUP_PAGE_ROWS)
        return true
    }

    /** Media candidates streamed outside store access; successful uploads deduplicate through backup_media. */
    fun forEachMedia(
        access: BackupStoreAccess,
        emit: (ArchivedMedia) -> Boolean,
    ): Boolean = scanConversations(access) { conversation ->
        var after: MessageCursor? = null
        var keepGoing = true
        do {
            val rows = access.withStore { it.messagesPage(conversation.id, after, BACKUP_PAGE_ROWS) }
            for (row in rows) {
                if (isArchived(row)) {
                    for (item in attachmentsOf(row)) {
                        if (!emit(item)) {
                            keepGoing = false
                            break
                        }
                    }
                }
                if (!keepGoing) break
            }
            after = nextPage(rows)
        } while (keepGoing && after != null)
        keepGoing
    }

    /** The attachments the paid tier uploads for [store]: those of archived messages, each attachment id once. */
    fun mediaOf(store: MessageStore): List<ArchivedMedia> {
        val media = LinkedHashMap<String, ArchivedMedia>()
        store.allConversations().forEach { conversation ->
            var after: MessageCursor? = null
            do {
                val rows = store.messagesPage(conversation.id, after, BACKUP_PAGE_ROWS)
                val archived = rows.filter { isArchived(it) }.flatMap(::attachmentsOf)
                archived.forEach { media.putIfAbsent(it.pointer.attachmentId, it) }
                after = nextPage(rows)
            } while (after != null)
        }
        return media.values.toList()
    }

    /**
     * [records] as the archive's plaintext, streamed into [output] (not closed): gzip of one JSON line each, every line
     * ending in `\n`. Only one line is ever in memory.
     */
    fun encodeTo(
        records: List<BackupRecord>,
        output: OutputStream,
    ) = encodeTo(output) { emit -> records.forEach(emit) }

    /** The records [produce] emits as the archive's plaintext, streamed into [output] (not closed), line by line. */
    private fun encodeTo(
        output: OutputStream,
        produce: ((BackupRecord) -> Unit) -> Unit,
    ) {
        val gzip = ArchiveGzip(output)
        try {
            produce { gzip.write((BackupRecords.write(it) + "\n").toByteArray(Charsets.UTF_8)) }
            gzip.finish()
        } finally {
            gzip.end()
        }
    }

    /**
     * [records] as the archive's plaintext, whole, in memory ([encodeTo] into an array) — for a test or a small
     * caller, never the backup path: the array is drawn from [buffers] and never given back, so a backup built on it
     * shows its full-archive size in the budget test.
     */
    fun encode(records: List<BackupRecord>): ByteArray = held(ByteArrayOutputStream().also { encodeTo(records, it) })

    /**
     * The backup path (MSGR-11.28-ANDROID): [access]'s store, scanned page by page ([forEachRecord]) → gzip → chunked
     * AEAD under [archiveKey] with a fresh base nonce, streamed into [output] (not closed) as the uploaded object —
     * byte for byte [seal] of [encode] of [records]. Live memory is two chunks from [buffers] plus one page of at most
     * [BACKUP_PAGE_ROWS] rows ([BACKUP_MEMORY_BUDGET_BYTES]), whatever the archive's length: each page is sealed before
     * the next is read. Returns the object's length. A failure throws (IOException for a stream) with the buffers
     * given back.
     */
    fun write(
        access: BackupStoreAccess,
        createdAt: Long,
        tier: BackupTier,
        archiveKey: ByteArray,
        output: OutputStream,
    ): Long = sealRecords(archiveKey, output) { emit -> forEachRecord(access, createdAt, tier, emit) }

    /** [records], already whole in memory, through the same gzip → chunked AEAD stream — for a test or a vector. */
    fun write(
        records: List<BackupRecord>,
        archiveKey: ByteArray,
        output: OutputStream,
    ): Long = sealRecords(archiveKey, output) { emit -> records.forEach(emit) }

    private fun sealRecords(
        archiveKey: ByteArray,
        output: OutputStream,
        produce: ((BackupRecord) -> Unit) -> Unit,
    ): Long = SealedObjects.sealingStream(cipher, archiveKey, newNonce(), output, buffers).use { sealing ->
        encodeTo(sealing, produce)
        sealing.finish()
    }

    /**
     * Seals [plaintext] under [archiveKey] into [output] as the uploaded object: the 12-byte base nonce, then the
     * chunked-AEAD ciphertext. Returns the object's length. [output] is not closed.
     */
    fun seal(
        plaintext: ByteArray,
        archiveKey: ByteArray,
        output: OutputStream,
    ): Long = SealedObjects.seal(cipher, ByteArrayInputStream(plaintext), archiveKey, newNonce(), output)

    /**
     * Opens an uploaded object of [length] bytes ([open] reads it from the start) under [archiveKey]: the nonce, then
     * every chunk's tag checked. Null when it is not a sealed archive or does not open under this key — nothing is
     * returned from a tampered or truncated object. Whole, in memory, drawn from [buffers] and never given back — for a
     * test, never the restore path (which is [authenticate] then [restore]).
     */
    fun open(
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
    ): ByteArray? {
        val plain = ByteArrayOutputStream()
        return if (SealedObjects.open(cipher, length, open, archiveKey, plain)) held(plain) else null
    }

    /**
     * True when the whole uploaded object of [length] bytes ([open] reads it from the start) opens under [archiveKey]:
     * every chunk's tag, the last one's final flag, nothing truncated (MSGR-11.28-ANDROID). Streams chunk by chunk and
     * keeps nothing; a restore runs it before [restore], so no line is parsed — and no row imported — from an object
     * whose final chunk is corrupt.
     */
    fun authenticate(
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
    ): Boolean = SealedObjects.authenticate(cipher, length, open, archiveKey, buffers)

    /**
     * The restore path (MSGR-11.28-ANDROID): the uploaded object of [length] bytes ([open] reads it from the start,
     * each call a fresh stream), already [authenticate]d under [archiveKey], streamed into [access]'s store. One
     * validating pass over the object, then inside ONE [BackupStoreAccess.withStore] and the store's one import
     * transaction ([app.msgr.core.messaging.BackupRowStore.importBackupStream]) one pass writing the conversations and
     * messages and one writing reactions and pins — each row written as its line is read, never collected. Every pass
     * holds two cipher chunks from [buffers]; what else is held is per conversation (its record and its newest
     * message, for the preview), never per message. A failure or a throw imports nothing.
     */
    fun restore(
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
        access: BackupStoreAccess,
    ): ArchiveRestore = ArchiveImport(this).restore(length, open, archiveKey, access)

    /**
     * The uploaded object of [length] bytes ([open] reads it from the start) under [archiveKey], opened and parsed as a
     * stream: chunk → gunzip → one line at a time, empty lines skipped, each line its record or null when unreadable,
     * handed to [read] as a lazy sequence. Null when it does not open or the gzip breaks. A bad chunk is caught only
     * when reached, so [authenticate] the whole object first.
     */
    internal fun <T> streamRecords(
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
        read: (Sequence<BackupRecord?>) -> T,
    ): T? = try {
        SealedObjects.openingStream(cipher, length, open(), archiveKey, buffers).use { plaintext ->
            GZIPInputStream(plaintext, GZIP_BUFFER).bufferedReader(Charsets.UTF_8).use { reader ->
                read(reader.lineSequence().filter { it.isNotEmpty() }.map(BackupRecords::read))
            }
        }
    } catch (_: IOException) {
        null
    }

    /**
     * The records of the uploaded object of [length] bytes ([open] reads it from the start) under [archiveKey], whole,
     * in a list — for a test, never the restore path ([restore]). Null when it does not open or does not parse
     * ([decodeLines]).
     */
    fun read(
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
    ): List<BackupRecord>? = try {
        SealedObjects.openingStream(cipher, length, open(), archiveKey, buffers).use(::decodeFrom)
    } catch (_: IOException) {
        null
    }

    /** The records of an opened archive's [plaintext]; null when a line is unreadable or the header is not first. */
    fun decode(plaintext: ByteArray): List<BackupRecord>? = try {
        decodeFrom(ByteArrayInputStream(plaintext))
    } catch (_: IOException) {
        null
    }

    /**
     * The records of an archive's plaintext [lines], read one at a time: empty lines skipped, any unreadable line
     * refuses the whole archive, and there is exactly one header and it is first. Null when refused.
     */
    // detekt ReturnCount: an unreadable line and a misplaced header each refuse the whole archive.
    @Suppress("ReturnCount")
    fun decodeLines(lines: Sequence<String>): List<BackupRecord>? {
        val records = mutableListOf<BackupRecord>()
        for (line in lines) {
            if (line.isEmpty()) continue
            val record = BackupRecords.read(line) ?: return null
            if ((record is BackupRecord.Header) != records.isEmpty()) return null
            records += record
        }
        return records.takeIf { it.isNotEmpty() }
    }

    /** gunzip [plaintext] and parse it line by line; throws IOException for a broken gzip. */
    private fun decodeFrom(plaintext: InputStream): List<BackupRecord>? {
        val reader = GZIPInputStream(plaintext, GZIP_BUFFER).bufferedReader(Charsets.UTF_8)
        return reader.use { decodeLines(it.lineSequence()) }
    }

    /** An array from [buffers] holding [bytes] — the in-memory helpers' accounted copy, never given back. */
    private fun held(bytes: ByteArrayOutputStream): ByteArray {
        val copy = buffers.allocate(bytes.size())
        bytes.toByteArray().copyInto(copy)
        return copy
    }

    /** [store] reached directly, for the whole-list [records]. */
    private class Direct(
        private val store: MessageStore,
    ) : BackupStoreAccess {
        override fun <T> withStore(block: (MessageStore) -> T): T = block(store)
    }

    /** gzip whose Deflater can be ended without writing anything more (a failed run must not finish the stream). */
    private class ArchiveGzip(
        output: OutputStream,
    ) : GZIPOutputStream(output, GZIP_BUFFER) {
        fun end() = def.end()
    }

    /**
     * The rows [records] restore into: conversations under their archived ids, messages under fresh ids with their
     * attachments Pending (the content downloads lazily, from the relay or the paid tier's media copy), reactions and
     * pins re-attached by (conversation, author, timestamp). Each conversation's preview and last_message_at come from
     * its newest restored message by the ONE preview rule; nothing is unread. Null when a message names a
     * conversation the archive does not hold. The whole-in-memory form, for tests: a restore is [restore].
     */
    // detekt ReturnCount: no header and a message naming no archived conversation each refuse the whole archive.
    @Suppress("ReturnCount")
    fun toImport(records: List<BackupRecord>): BackupImport? {
        val header = records.firstOrNull() as? BackupRecord.Header ?: return null
        val conversations = records.filterIsInstance<BackupRecord.Conversation>().associateBy { it.id }
        val messages =
            records.filterIsInstance<BackupRecord.Message>().map { record ->
                if (record.conversationId !in conversations) return null
                messageRow(record)
            }
        val byTarget = messages.associateBy { Triple(it.conversationId, it.senderAci, it.sentAt) }
        val reactions =
            records.filterIsInstance<BackupRecord.Reaction>().mapNotNull { reaction ->
                val key = Triple(reaction.conversationId, reaction.targetAuthorAci, reaction.targetTimestamp)
                byTarget[key]?.let { StoredReaction(it.id, reaction.authorAci, reaction.emoji) }
            }
        val pins =
            records.filterIsInstance<BackupRecord.Pin>().mapIndexedNotNull { index, pin ->
                val target = byTarget[Triple(pin.conversationId, pin.targetAuthorAci, pin.targetTimestamp)]
                // The record keeps pin ORDER, not pin time: re-pinned in archive order, oldest first.
                target?.let { StoredPin(pin.conversationId, it.id, header.createdAt + index) }
            }
        val newest = messages.groupBy { it.conversationId }.mapValues { (_, rows) -> rows.maxBy { it.sentAt } }
        val rows = conversations.values.map { conversationRow(it, newest[it.id]) }
        return BackupImport(rows, messages, reactions, pins)
    }

    private fun conversationRecord(row: ConversationRow): BackupRecord.Conversation = BackupRecord.Conversation(
        id = row.id,
        kind = row.kind.sql,
        peerAci = row.peerAci,
        groupId = if (row.kind == ConversationKind.Group) row.id else null,
        title = row.title ?: row.peerAci.orEmpty(),
        pinned = row.pinned,
        muted = row.muted,
        timerSeconds = row.expireTimerSeconds.coerceAtLeast(0),
    )

    private fun messageRecord(
        row: MessageRow,
        store: MessageStore,
    ): BackupRecord.Message = BackupRecord.Message(
        conversationId = row.conversationId,
        senderAci = row.senderAci,
        timestamp = row.sentAt,
        // A voice note's body is its duration, which its pointer already carries.
        body = if (row.kind == MessageKind.Voice) null else row.body,
        quote = row.quote?.let { archivedQuote(it, row.conversationId, store) },
        status = (row.status ?: MessageStatus.Read).sql,
        expireTimerSeconds = row.expireTimerSeconds.takeIf { it > 0 },
        attachments = row.attachments.sortedBy { it.index }.map { it.pointer },
    )

    /**
     * [quote] as archived: a quote carries a copy of its original's text, so unless that original is itself archived
     * (the same conversation's row at (timestamp, authorAci), looked up in [store], passes [isArchived]) the text is
     * blanked — the reference (timestamp, authorAci) stays, and an original that is excluded, deleted or expired leaks
     * nothing (MSGR-11.27). A lookup, not a set of every archived key, so the scan holds nothing per message.
     */
    private fun archivedQuote(
        quote: Quote,
        conversationId: String,
        store: MessageStore,
    ): Quote {
        val original = store.findMessage(conversationId, quote.authorAci, quote.timestamp)
        return if (original != null && isArchived(original)) quote else quote.copy(text = "")
    }

    private fun reactionRecord(
        target: MessageRow,
        reaction: StoredReaction,
    ): BackupRecord.Reaction = BackupRecord.Reaction(
        conversationId = target.conversationId,
        targetTimestamp = target.sentAt,
        targetAuthorAci = target.senderAci,
        authorAci = reaction.authorAci,
        emoji = reaction.emoji,
    )

    /** The row [record] restores as: a fresh id, its attachments Pending. */
    internal fun messageRow(record: BackupRecord.Message): MessageRow {
        val timer = ExpiryRules.timerOf(record.expireTimerSeconds)
        val voice = record.attachments.singleOrNull()?.takeIf(AttachmentPointer::isVoice)
        val kind =
            when {
                record.attachments.isEmpty() -> MessageKind.Text
                voice != null -> MessageKind.Voice
                else -> MessageKind.Attachment
            }
        // A message still Sending when it was archived has no outbox here: it restores as Failed (tap to retry).
        val status = MessageStatus.fromSql(record.status)?.advance(MessageStatus.Failed) ?: MessageStatus.Read
        return MessageRow(
            id = UUID.randomUUID().toString(),
            conversationId = record.conversationId,
            senderAci = record.senderAci,
            sentAt = record.timestamp,
            body = if (voice != null) voice.durationMs?.toString() else record.body,
            status = status,
            quote = record.quote,
            expireAt = ExpiryRules.expireAt(record.timestamp, timer),
            kind = kind,
            attachments = record.attachments.mapIndexed { index, pointer ->
                StoredAttachment(index, pointer, AttachmentState.Pending)
            },
            expireTimerSeconds = timer,
        )
    }

    /** The row [record] restores as, its preview and last_message_at from [newest], its newest restored message. */
    internal fun conversationRow(
        record: BackupRecord.Conversation,
        newest: MessageRow?,
    ): ConversationRow {
        val kind = ConversationKind.fromSql(record.kind)
        val sender = newest?.takeIf { it.senderAci == record.peerAci }?.let { record.title }
        val preview = newest?.let { MessagePreview.of(it, sender) }
        return ConversationRow(
            id = record.id,
            kind = kind,
            peerAci = record.peerAci,
            title = record.title,
            pinned = record.pinned,
            muted = record.muted,
            previewKind = preview?.kind?.sql,
            previewText = preview?.text,
            previewMeta = preview?.metaJson,
            lastMessageAt = newest?.sentAt,
            expireTimerSeconds = record.timerSeconds,
        )
    }

    /** One attachment the paid tier backs up: where its plaintext is on this device, and the pointer naming it. */
    data class ArchivedMedia(
        val messageId: String,
        val index: Int,
        val pointer: AttachmentPointer,
        val state: AttachmentState,
    ) {
        override fun toString(): String = "ArchivedMedia(messageId=$messageId, index=$index)"
    }

    /** The archive rules other code reads. */
    companion object {
        /**
         * True when [row] belongs in an archive: something a person sent (text, voice, photos or files), with no timer
         * under one day and nothing view-once.
         */
        fun isArchived(row: MessageRow): Boolean = row.kind in ARCHIVED_KINDS &&
            !row.backupExcluded &&
            !ExpiryRules.backupExcluded(row.expireTimerSeconds) &&
            row.attachments.none { it.pointer.viewOnce }

        private val ARCHIVED_KINDS = setOf(MessageKind.Text, MessageKind.Voice, MessageKind.Attachment)

        /** [row]'s attachments as the paid tier uploads them. */
        private fun attachmentsOf(row: MessageRow): List<ArchivedMedia> = row.attachments.map {
            ArchivedMedia(row.id, it.index, it.pointer, it.state)
        }

        /** Where the page after [rows] starts; null when [rows] is short, so the last page. */
        private fun nextPage(rows: List<MessageRow>): MessageCursor? {
            if (rows.size < BACKUP_PAGE_ROWS) return null
            return rows.last().let { MessageCursor(it.sentAt, it.id) }
        }

        /** gzip's own buffer, either direction: fixed, a rounding error next to the two cipher chunks. */
        private const val GZIP_BUFFER = 8 * 1024
    }
}
