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
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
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
 * Pure JVM so the round trip is a unit test. The plaintext only ever exists in memory: the gzip is built in a byte
 * array and sealed from there; a restore opens into memory and parses from there.
 */
// detekt TooManyFunctions: one class owns both directions of the archive (rows → records → sealed bytes and back).
@Suppress("TooManyFunctions")
class BackupArchive(
    private val cipher: AttachmentCipher = AttachmentCipher(),
    private val newNonce: () -> ByteArray = AttachmentCipher::newNonce,
) {
    /** The archive's records for [store]: the header (at [createdAt], for [tier]) first, then the store's rows. */
    fun records(
        store: MessageStore,
        createdAt: Long,
        tier: BackupTier,
    ): List<BackupRecord> {
        val conversations = store.allConversations()
        val records = mutableListOf<BackupRecord>(BackupRecord.Header(createdAt, tier))
        conversations.forEach { records += conversationRecord(it) }
        conversations.forEach { conversation ->
            val archived = store.messages(conversation.id).filter { isArchived(it) }
            val archivedKeys = archived.mapTo(HashSet()) { it.sentAt to it.senderAci }
            archived.forEach { records += messageRecord(it, archivedKeys) }
            val byId = archived.associateBy { it.id }
            store.reactions(byId.keys).forEach { (messageId, reactions) ->
                val target = byId.getValue(messageId)
                reactions.forEach { records += reactionRecord(target, it) }
            }
            store.pins(conversation.id).forEach { pin ->
                byId[pin.messageId]?.let { records += BackupRecord.Pin(conversation.id, it.sentAt, it.senderAci) }
            }
        }
        return records
    }

    /** The attachments the paid tier uploads for [store]: those of archived messages, each attachment id once. */
    fun mediaOf(store: MessageStore): List<ArchivedMedia> = store
        .allConversations()
        .flatMap { conversation -> store.messages(conversation.id).filter { isArchived(it) } }
        .flatMap { row -> row.attachments.map { ArchivedMedia(row.id, it.index, it.pointer, it.state) } }
        .distinctBy { it.pointer.attachmentId }

    /** [records] as the archive's plaintext: gzip of one JSON line each, every line ending in `\n`. */
    fun encode(records: List<BackupRecord>): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { gzip ->
            records.forEach { gzip.write((BackupRecords.write(it) + "\n").toByteArray(Charsets.UTF_8)) }
        }
        return bytes.toByteArray()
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
     * returned from a tampered or truncated object.
     */
    fun open(
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
    ): ByteArray? {
        val plain = ByteArrayOutputStream()
        return if (SealedObjects.open(cipher, length, open, archiveKey, plain)) plain.toByteArray() else null
    }

    /** The records of an opened archive's [plaintext]; null when a line is unreadable or the header is not first. */
    // detekt ReturnCount: a broken gzip and an unreadable line each refuse the whole archive.
    @Suppress("ReturnCount")
    fun decode(plaintext: ByteArray): List<BackupRecord>? {
        val lines =
            try {
                GZIPInputStream(ByteArrayInputStream(plaintext)).bufferedReader(Charsets.UTF_8).use { it.readLines() }
            } catch (_: IOException) {
                return null
            }
        val records = lines.filter { it.isNotEmpty() }.map { BackupRecords.read(it) ?: return null }
        val headers = records.count { it is BackupRecord.Header }
        return records.takeIf { headers == 1 && it.firstOrNull() is BackupRecord.Header }
    }

    /**
     * The rows [records] restore into: conversations under their archived ids, messages under fresh ids with their
     * attachments Pending (the content downloads lazily, from the relay or the paid tier's media copy), reactions and
     * pins re-attached by (conversation, author, timestamp). Each conversation's preview and last_message_at come from
     * its newest restored message by the ONE preview rule; nothing is unread. Null when a message names a
     * conversation the archive does not hold.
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
        archivedKeys: Set<Pair<Long, String>>,
    ): BackupRecord.Message = BackupRecord.Message(
        conversationId = row.conversationId,
        senderAci = row.senderAci,
        timestamp = row.sentAt,
        // A voice note's body is its duration, which its pointer already carries.
        body = if (row.kind == MessageKind.Voice) null else row.body,
        quote = row.quote?.let { archivedQuote(it, archivedKeys) },
        status = (row.status ?: MessageStatus.Read).sql,
        expireTimerSeconds = row.expireTimerSeconds.takeIf { it > 0 },
        attachments = row.attachments.sortedBy { it.index }.map { it.pointer },
    )

    /**
     * [quote] as archived: a quote carries a copy of its original's text, so unless that original is itself archived
     * ([archivedKeys], the same conversation's rows that passed [isArchived]) the text is blanked — the reference
     * (timestamp, authorAci) stays, and an original that is excluded, deleted or expired leaks nothing (MSGR-11.27).
     */
    private fun archivedQuote(
        quote: Quote,
        archivedKeys: Set<Pair<Long, String>>,
    ): Quote = if (quote.timestamp to quote.authorAci in archivedKeys) quote else quote.copy(text = "")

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

    private fun messageRow(record: BackupRecord.Message): MessageRow {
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

    private fun conversationRow(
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
    }
}
