package app.msgr.core.backup

import app.msgr.core.messaging.BackupImportSink
import app.msgr.core.messaging.StoredPin
import app.msgr.core.messaging.StoredReaction
import java.io.InputStream

/** How [BackupArchive.restore] ended. */
sealed interface ArchiveRestore {
    /** Every row landed in one transaction: [conversations] conversations and [messages] messages. */
    data class Imported(
        val conversations: Int,
        val messages: Int,
    ) : ArchiveRestore

    /** The object opened but a line, the header or a reference is not importable; nothing written. */
    data object Unreadable : ArchiveRestore

    /** The store already holds a conversation or a message; nothing written. */
    data object StoreNotEmpty : ArchiveRestore
}

/**
 * Compatible four-pass restore: validate, conversations, messages/previews, then reactions/pins.
 * The encrypted file is the replay buffer; the store transaction provides indexed lookups instead of retained maps.
 */
internal class ArchiveImport(private val archive: BackupArchive) {
    fun restore(
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
        access: BackupStoreAccess,
    ): ArchiveRestore {
        val header = validate(length, open, archiveKey) ?: return ArchiveRestore.Unreadable
        var written = true
        var conversations = 0
        var messages = 0
        val imported = access.withStore { store ->
            store.importBackupStream { sink ->
                written = archive.streamRecords(length, open, archiveKey) { records ->
                    records.all { record ->
                        if (record is BackupRecord.Conversation) {
                            sink.conversation(archive.conversationRow(record, null))
                        }
                        record != null
                    }
                } == true
                if (written) {
                    written = archive.streamRecords(length, open, archiveKey) { records ->
                        records.all { record ->
                            if (record is BackupRecord.Message) {
                                messages++
                                sink.archiveMessage(archive.messageRow(record))
                            } else {
                                record != null
                            }
                        }
                    } == true
                }
                if (written) written = attachments(header.createdAt, length, open, archiveKey, sink)
                conversations = sink.conversationCount()
                written
            }
        }
        return when {
            imported -> ArchiveRestore.Imported(conversations, messages)
            written -> ArchiveRestore.StoreNotEmpty
            else -> ArchiveRestore.Unreadable
        }
    }

    /** Only the header is retained; references are checked transactionally against imported conversations. */
    private fun validate(length: Long, open: () -> InputStream, archiveKey: ByteArray): BackupRecord.Header? {
        var first = true
        var header: BackupRecord.Header? = null
        val readable = archive.streamRecords(length, open, archiveKey) { records ->
            records.all { record ->
                val ordered = record != null && (record is BackupRecord.Header) == first
                first = false
                if (record is BackupRecord.Header) header = record
                ordered
            }
        } == true
        return header.takeIf { readable }
    }

    /** Final pass: indexed message lookups reattach reactions and pins without retaining message bodies. */
    private fun attachments(
        createdAt: Long,
        length: Long,
        open: () -> InputStream,
        archiveKey: ByteArray,
        sink: BackupImportSink,
    ): Boolean {
        var pinIndex = 0
        return archive.streamRecords(length, open, archiveKey) { records ->
            records.all { record ->
                when (record) {
                    is BackupRecord.Reaction ->
                        sink.findMessage(record.conversationId, record.targetAuthorAci, record.targetTimestamp)?.let {
                            sink.reaction(StoredReaction(it.id, record.authorAci, record.emoji))
                        }
                    is BackupRecord.Pin -> {
                        val pinnedAt = createdAt + pinIndex++
                        sink.findMessage(record.conversationId, record.targetAuthorAci, record.targetTimestamp)?.let {
                            sink.pin(StoredPin(record.conversationId, it.id, pinnedAt))
                        }
                    }
                    else -> Unit
                }
                record != null
            }
        } == true
    }
}
