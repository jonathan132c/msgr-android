package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.MessagePreview

/**
 * Everything a restore writes, in one batch (MSGR-9.2-ANDROID): [conversations] keep their archived ids and carry the
 * preview and last_message_at the importer computed; [messages] carry their attachments (Pending — the content
 * downloads lazily); [reactions] and [pins] name messages of [messages] by id. The whole-in-memory form, for tests and
 * small callers: a restore streams through [BackupRowStore.importBackupStream] instead (MSGR-11.28-ANDROID).
 */
data class BackupImport(
    val conversations: List<ConversationRow>,
    val messages: List<MessageRow>,
    val reactions: List<StoredReaction>,
    val pins: List<StoredPin>,
) {
    override fun toString(): String = "BackupImport(conversations=${conversations.size}, messages=${messages.size})"
}

/**
 * Where one page of an archive scan ends (MSGR-11.28-ANDROID): the next page starts strictly after this
 * ([sentAt], [id]) in the scan's (sent_at, id) order.
 */
data class MessageCursor(
    val sentAt: Long,
    val id: String,
)

/** Stable order for one conversation's archived pins. */
data class PinCursor(val pinnedAt: Long, val messageId: String)

/** One creation-ordered conversation and the stable cursor for the next bounded read. */
data class ConversationScanRow(val cursor: Long, val row: ConversationRow)

/**
 * The restore's writes inside [BackupRowStore.importBackupStream]'s one transaction (MSGR-11.28-ANDROID), one row at
 * a time and exactly as given — no preview rewrite, no unread count, no default-timer seeding.
 */
interface BackupImportSink {
    /** Inserts [row] under its archived id, with the preview and last_message_at the importer computed. */
    fun conversation(row: ConversationRow)

    /** A restored conversation already in this transaction, without loading other rows. */
    fun conversation(id: String): ConversationRow?

    /** Unique conversations written inside this transaction. */
    fun conversationCount(): Int

    /** Inserts an archive message and advances its conversation preview only for a strictly newer timestamp. */
    fun archiveMessage(row: MessageRow): Boolean {
        val current = conversation(row.conversationId) ?: return false
        message(row)
        if (current.lastMessageAt == null || row.sentAt > current.lastMessageAt) {
            val sender = current.title.takeIf { row.senderAci == current.peerAci }
            val preview = MessagePreview.of(row, sender)
            conversation(
                current.copy(
                    previewKind = preview?.kind?.sql,
                    previewText = preview?.text,
                    previewMeta = preview?.metaJson,
                    lastMessageAt = row.sentAt,
                ),
            )
        }
        return true
    }

    /** Inserts [row] and its attachments; its conversation is already written. */
    fun message(row: MessageRow)

    /**
     * The message [senderAci] sent at [sentAt] in [conversationId] among the rows written so far, or null: how a
     * restored reaction or pin finds the message it names.
     */
    fun findMessage(
        conversationId: String,
        senderAci: String,
        sentAt: Long,
    ): MessageRow?

    /** Inserts [reaction] on a message already written. */
    fun reaction(reaction: StoredReaction)

    /** Inserts [pin] of a message already written. */
    fun pin(pin: StoredPin)
}

/**
 * The secure-backup half of the message store (MSGR-9.2-ANDROID): the bulk reads an archive is built from, the one
 * bulk write a restore makes, and backup_media (migration 0011), the record of which attachments the paid tier already
 * uploaded. Every [MessageStore] is one, like [MessageActionStore]; BackupRowStoreContractTest holds the in-memory and
 * SQL stores equal on it.
 *
 * Mechanics only: what an archive includes (no timer under a day, no view-once, never settings, sessions or pre-keys)
 * is app.msgr.core.backup's rule. Blocking and not thread-safe beyond each call, like [MessageStore].
 */
interface BackupRowStore {
    /** Every conversation, in creation order (the order a restore re-creates them in). */
    fun allConversations(): List<ConversationRow>

    /** At most [limit] conversations in creation order, strictly after stable [after] (zero starts the scan). */
    fun conversationsPage(after: Long, limit: Int): List<ConversationScanRow>

    /** At most [limit] reactions, in unique author order, strictly after [afterAuthor]. */
    fun reactionsPage(messageId: String, afterAuthor: String?, limit: Int): List<StoredReaction>

    /** At most [limit] pins in (pinnedAt, messageId) order, strictly after [after]. */
    fun pinsPage(conversationId: String, after: PinCursor?, limit: Int): List<StoredPin>

    /**
     * One page of [conversationId]'s messages for an archive scan (MSGR-11.28-ANDROID): at most [limit] rows, with
     * their attachments, in (sent_at, id) order, strictly after [after] (null: from the first). A page shorter than
     * [limit] is the last, so a scan never holds more than [limit] rows however long the history is.
     */
    fun messagesPage(
        conversationId: String,
        after: MessageCursor?,
        limit: Int,
    ): List<MessageRow>

    /**
     * Writes all of [batch] in ONE transaction, exactly as given (through [importBackupStream]). Refuses (false,
     * writing nothing) when the store already holds a conversation or a message.
     */
    fun importBackup(batch: BackupImport): Boolean = importBackupStream { sink ->
        batch.conversations.forEach(sink::conversation)
        batch.messages.forEach(sink::message)
        batch.reactions.forEach(sink::reaction)
        batch.pins.forEach(sink::pin)
        true
    }

    /**
     * The streamed restore write (MSGR-11.28-ANDROID): runs [fill] against a [BackupImportSink] inside ONE
     * transaction, so a restore never holds the whole archive's rows — they are written as the archive is read.
     * Commits only when [fill] returns true; when it returns false or throws (the throw propagates), nothing is
     * written. Refuses (false, without calling [fill]) when the store already holds a conversation or a message: a
     * restore only ever fills a fresh install.
     */
    fun importBackupStream(fill: (BackupImportSink) -> Boolean): Boolean

    /** True when attachment [attachmentId]'s media copy was already uploaded (a backup_media row exists). */
    fun isMediaBackedUp(attachmentId: String): Boolean

    /** Records that [attachmentId]'s media copy was uploaded at [uploadedAt]; a second call keeps the first row. */
    fun markMediaBackedUp(
        attachmentId: String,
        uploadedAt: Long,
    )

    /** Forgets every uploaded media copy (backups turned off: the server deleted them). */
    fun clearMediaBackups()
}
