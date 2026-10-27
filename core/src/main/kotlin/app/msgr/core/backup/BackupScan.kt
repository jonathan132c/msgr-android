package app.msgr.core.backup

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Quote
import app.msgr.core.messaging.ConversationScanRow
import app.msgr.core.messaging.LinkPreviewRows
import app.msgr.core.messaging.MessageCursor
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.PinCursor
import java.util.concurrent.CancellationException

/**
 * Thrown out of a backup scan ([BackupArchive.write], [BackupArchive.forEachRecord], [BackupArchive.forEachMedia]) when
 * its `cancelled` check answered true at a page boundary (MSGR-11.29-ANDROID). Never thrown inside a store access, so
 * the store is already released when it propagates; [BackupClient.backUp] turns it into [BackupFailure.Cancelled].
 */
class BackupCancelledException : CancellationException("backup cancelled")

/**
 * The backup's store scan (MSGR-11.28-ANDROID paging; MSGR-11.29-ANDROID short holds, snapshot boundary,
 * cancellation): every read of [access]'s store is ONE short [BackupStoreAccess.withStore] that reads one page of at
 * most [BACKUP_PAGE_ROWS] rows and copies it into immutable records inside that hold; emitting, gzip, the AEAD and any
 * upload happen after the hold returns, so msgr.db's single writer is free between pages for ordinary message writes.
 * [cancelled] is checked before each hold — never inside one — and a true answer throws [BackupCancelledException].
 *
 * Snapshot boundary — what an archive of a store that changes while it is scanned holds:
 * - The conversation set is fixed by the header pass: the message pass visits only conversations whose creation
 *   cursor is at or before the last one the header pass listed, so no message record names a conversation the
 *   archive lacks (one created mid-scan waits for the next backup). One Long, no per-conversation set.
 * - Each page is consistent with one store state: a message and its quote's archivability are read in the same hold.
 *   Pages are cursor-strict in (sent_at, id), so no row is archived twice; a message inserted behind its
 *   conversation's cursor, or after that conversation was scanned, is absent until the next backup.
 * - Each conversation's pin set is fixed before its message pass: the scan reads which messages were pinned, notes
 *   the archived identity of each of them its message pass actually emits, and the pins pass archives a pin only when
 *   its target is one of those noted — so a pin never names a message the archive lacks, even one inserted behind the
 *   cursor (the scan never emitted it). A pin added, or a message pinned, after that read waits for the next backup;
 *   one unpinned mid-scan is dropped. The note is bounded by the conversation's pins, never by its messages. A
 *   reaction is read right after its message's page, and a deleted message's reactions go with it. A restore still
 *   drops any reaction or pin whose target it cannot find, and a quote whose original is not archived keeps only its
 *   reference (MSGR-11.27-ANDROID).
 */
internal class BackupScan(
    private val access: BackupStoreAccess,
    private val cancelled: () -> Boolean,
) {
    /** The archive's records in archive order: header, every conversation, then per conversation messages and pins. */
    fun records(
        createdAt: Long,
        tier: BackupTier,
        emit: (BackupRecord) -> Unit,
    ) {
        emit(BackupRecord.Header(createdAt, tier))
        var bound = 0L
        conversations(Long.MAX_VALUE) { entry ->
            emit(conversationRecord(entry.row))
            bound = entry.cursor
            true
        }
        conversations(bound) { entry ->
            val pinned = pinnedTargets(entry.row.id)
            val emitted = messages(entry.row.id, pinned, emit)
            pins(entry.row.id, emitted, emit)
            true
        }
    }

    /** Each archived attachment, page by page, handed to [emit] outside store access; false once [emit] says stop. */
    fun media(emit: (BackupArchive.ArchivedMedia) -> Boolean): Boolean {
        var keepGoing = true
        conversations(Long.MAX_VALUE) { entry ->
            var after: MessageCursor? = null
            while (keepGoing) {
                live()
                val rows = access.withStore { it.messagesPage(entry.row.id, after, BACKUP_PAGE_ROWS) }
                val items = rows.filter(BackupArchive::isArchived).flatMap(BackupArchive::attachmentsOf)
                keepGoing = items.all(emit)
                after = BackupArchive.nextPage(rows) ?: break
            }
            keepGoing
        }
        return keepGoing
    }

    /** Throws [BackupCancelledException] when [cancelled]; called only between holds. */
    private fun live() {
        if (cancelled()) throw BackupCancelledException()
    }

    /**
     * Visits conversations in creation order, one page per hold, up to and including creation cursor [upTo]; stops
     * early when [visit] returns false.
     */
    private fun conversations(
        upTo: Long,
        visit: (ConversationScanRow) -> Boolean,
    ) {
        var cursor = 0L
        do {
            live()
            val page = access.withStore { it.conversationsPage(cursor, BACKUP_PAGE_ROWS) }
            for (entry in page) {
                if (entry.cursor > upTo || !visit(entry)) return
                cursor = entry.cursor
            }
        } while (page.size == BACKUP_PAGE_ROWS)
    }

    /** Ids of the messages [conversationId] has pinned now, a page per hold: the pin set this backup can archive. */
    private fun pinnedTargets(conversationId: String): Set<String> {
        val targets = mutableSetOf<String>()
        var after: PinCursor? = null
        do {
            live()
            val pins = access.withStore { it.pinsPage(conversationId, after, BACKUP_PAGE_ROWS) }
            pins.mapTo(targets) { it.messageId }
            after = pins.lastOrNull()?.let { PinCursor(it.pinnedAt, it.messageId) }
        } while (pins.size == BACKUP_PAGE_ROWS)
        return targets
    }

    /**
     * [conversationId]'s archived messages and their reactions, a page per hold, the page's records built inside it;
     * returns the emitted record of each message in [pinned] this pass actually archived, by message id.
     */
    private fun messages(
        conversationId: String,
        pinned: Set<String>,
        emit: (BackupRecord) -> Unit,
    ): Map<String, BackupRecord.Message> {
        var after: MessageCursor? = null
        val emitted = mutableMapOf<String, BackupRecord.Message>()
        do {
            live()
            val page =
                access.withStore { store ->
                    val rows = store.messagesPage(conversationId, after, BACKUP_PAGE_ROWS)
                    val records = rows.filter(BackupArchive::isArchived).map { it.id to messageRecord(it, store) }
                    MessagePage(rows.lastOrNull()?.let { MessageCursor(it.sentAt, it.id) }, rows.size, records)
                }
            page.records.forEach { (id, record) ->
                emit(record)
                if (id in pinned) emitted[id] = record
                reactions(id, record, emit)
            }
            after = page.last.takeIf { page.size == BACKUP_PAGE_ROWS }
        } while (after != null)
        return emitted
    }

    private fun reactions(
        messageId: String,
        target: BackupRecord.Message,
        emit: (BackupRecord) -> Unit,
    ) {
        var author: String? = null
        do {
            live()
            val reactions = access.withStore { it.reactionsPage(messageId, author, BACKUP_PAGE_ROWS) }
            reactions.forEach {
                emit(
                    BackupRecord.Reaction(
                        conversationId = target.conversationId,
                        targetTimestamp = target.timestamp,
                        targetAuthorAci = target.senderAci,
                        authorAci = it.authorAci,
                        emoji = it.emoji,
                    ),
                )
            }
            author = reactions.lastOrNull()?.authorAci
        } while (reactions.size == BACKUP_PAGE_ROWS)
    }

    /**
     * [conversationId]'s pins still present, a page per hold, each archived only when its target is in [emitted]
     * (pinned before the message pass and emitted by it), named by the identity the archive holds for it.
     */
    private fun pins(
        conversationId: String,
        emitted: Map<String, BackupRecord.Message>,
        emit: (BackupRecord) -> Unit,
    ) {
        var after: PinCursor? = null
        do {
            live()
            val pins = access.withStore { it.pinsPage(conversationId, after, BACKUP_PAGE_ROWS) }
            pins.forEach { pin ->
                val target = emitted[pin.messageId] ?: return@forEach
                emit(BackupRecord.Pin(conversationId, target.timestamp, target.senderAci))
            }
            after = pins.lastOrNull()?.let { PinCursor(it.pinnedAt, it.messageId) }
        } while (pins.size == BACKUP_PAGE_ROWS)
    }

    /** One message page's copy, made inside its hold. */
    private class MessagePage(
        val last: MessageCursor?,
        val size: Int,
        val records: List<Pair<String, BackupRecord.Message>>,
    )

    private companion object {
        /**
         * A direct conversation's title is derived on device ([app.msgr.core.profile.ContactTitle]) and may be the
         * device address-book name (MSGR-2.11-ANDROID), which is never uploaded — so the archive names a direct
         * conversation by its peer aci and the restoring device retitles it from what it knows. A group title is the
         * group's own state and is archived as is.
         */
        fun conversationRecord(row: ConversationRow): BackupRecord.Conversation = BackupRecord.Conversation(
            id = row.id,
            kind = row.kind.sql,
            peerAci = row.peerAci,
            groupId = if (row.kind == ConversationKind.Group) row.id else null,
            title = (if (row.kind == ConversationKind.Direct) null else row.title) ?: row.peerAci.orEmpty(),
            pinned = row.pinned,
            muted = row.muted,
            timerSeconds = row.expireTimerSeconds.coerceAtLeast(0),
        )

        fun messageRecord(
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
            // A link-preview thumbnail (MSGR-5.12-ANDROID) is not part of the archive contract: it stays behind.
            attachments = LinkPreviewRows.withoutPreviewImage(row).sortedBy { it.index }.map { it.pointer },
        )

        /**
         * [quote] as archived: a quote carries a copy of its original's text, so unless that original is itself
         * archived (the same conversation's row at (timestamp, authorAci), looked up in [store] in the quoting page's
         * hold, passes [BackupArchive.isArchived]) the text is blanked — the reference (timestamp, authorAci) stays,
         * and an original that is excluded, deleted or expired leaks nothing (MSGR-11.27). A lookup, not a set of
         * every archived key, so the scan holds nothing per message.
         */
        fun archivedQuote(
            quote: Quote,
            conversationId: String,
            store: MessageStore,
        ): Quote {
            val original = store.findMessage(conversationId, quote.authorAci, quote.timestamp)
            return if (original != null && BackupArchive.isArchived(original)) quote else quote.copy(text = "")
        }
    }
}
