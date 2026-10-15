package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationRow

/**
 * Everything a restore writes, in one batch (MSGR-9.2-ANDROID): [conversations] keep their archived ids and carry the
 * preview and last_message_at the importer computed; [messages] carry their attachments (Pending — the content
 * downloads lazily); [reactions] and [pins] name messages of [messages] by id.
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

    /**
     * Writes all of [batch] in ONE transaction, exactly as given — no preview rewrite, no unread count, no
     * default-timer seeding — so a restore reproduces the archive row for row. Refuses (false, writing nothing) when
     * the store already holds a conversation or a message: a restore only ever fills a fresh install.
     */
    fun importBackup(batch: BackupImport): Boolean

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
