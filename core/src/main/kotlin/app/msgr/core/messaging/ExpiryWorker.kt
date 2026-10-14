package app.msgr.core.messaging

import app.msgr.core.chatlist.MessagePreview
import app.msgr.core.chatlist.MessagePreviewLine
import app.msgr.core.log.Logger

/**
 * The local deletion job of disappearing messages (MSGR-5.2-ANDROID): [runOnce] deletes every message whose expire_at
 * has passed on the injected [clock], with its attachment files, rewrites the preview of each conversation it touched
 * from the newest message left, and says when it is next due — the earliest expire_at still stored.
 *
 * Nothing here sleeps: :app's ExpiryRunner waits until the returned due time (or until an insert, a mark-read or a
 * timer change wakes it) and calls [runOnce] again, the same split as Outbox and OutboxRunner. A delete that is late
 * because the process was dead happens on the next start; the server never held the plaintext either way.
 *
 * Bounded (MSGR-11.26-ANDROID): the due rows are read and deleted [batchSize] at a time, each batch its own
 * transaction, until a batch comes back short — so the backlog a long-dead process left never sits in memory or holds
 * the single writer all at once, and one [runOnce] still deletes everything due. The previews of every conversation
 * the pass touched are then written in ONE [MessageStore.setPreviews], and [onConversationExpired] hears of each such
 * conversation once — :app cancels its notification there, whose text may be the body just deleted.
 *
 * Files go before rows: a crash between the two leaves rows whose files are gone, which the next run deletes, rather
 * than files no row names any more. [deleteFiles] gets each expired row with its attachments; :app removes its
 * encrypted copies (and any outbox ciphertext) from the attachment store.
 *
 * Blocking and NOT thread-safe; every store call is one call on the store's own writer.
 */
// detekt LongParameterList: each is one independent seam :app wires (store, account, clock, files, log, notification),
// plus the batch bound tests shrink; all but the store, account and clock are defaulted.
@Suppress("LongParameterList")
class ExpiryWorker(
    private val messages: MessageStore,
    private val selfAci: String,
    private val clock: () -> Long,
    private val deleteFiles: (MessageRow) -> Unit = {},
    private val logger: Logger? = null,
    private val onConversationExpired: (conversationId: String) -> Unit = {},
    private val batchSize: Int = BATCH_SIZE,
) {
    init {
        require(batchSize > 0) { "batchSize must be positive, was $batchSize" }
    }

    /**
     * Deletes everything due at [now] and rewrites the previews it changed. Returns the earliest expire_at left (epoch
     * ms), or null when no stored message expires.
     */
    fun runOnce(now: Long = clock()): Long? {
        val touched = LinkedHashSet<String>()
        do {
            val batch = messages.expiredMessages(now, batchSize)
            if (batch.isEmpty()) break
            batch.forEach(deleteFiles)
            val deleted = messages.deleteMessages(batch.map { it.id })
            batch.mapTo(touched) { it.conversationId }
            // A full batch may have more behind it; a batch that deleted nothing would be read again forever.
        } while (batch.size == batchSize && deleted > 0)
        if (touched.isNotEmpty()) {
            messages.setPreviews(touched.associateWith(::newestPreview))
            touched.forEach(onConversationExpired)
            logger?.info(TAG, "messages_expired")
        }
        return nextDueAt()
    }

    /** The earliest expire_at stored, or null: when [runOnce] next has work. */
    fun nextDueAt(): Long? = messages.earliestExpireAt()

    /**
     * [conversationId]'s preview from its newest message that has one (MessagePreview — a timer change or a
     * safety-number notice never does); null when none is left. Reads the history newest first, [PREVIEW_WINDOW] rows
     * per page (MSGR-11.26-ANDROID), so even a long run of preview-less rows is never read as one list.
     */
    private fun newestPreview(conversationId: String): MessagePreviewLine? {
        val conversation = messages.conversation(conversationId) ?: return null
        var skip = 0
        while (true) {
            val page = messages.olderMessages(conversationId, skip, PREVIEW_WINDOW)
            val preview =
                page.asReversed().firstNotNullOfOrNull { row ->
                    MessagePreview.of(row, if (row.senderAci == selfAci) null else conversation.title)
                }
            if (preview != null || page.size < PREVIEW_WINDOW) return preview
            skip += page.size
        }
    }

    private companion object {
        const val TAG = "msgr.expiry"

        /** Rows per page while looking for the newest preview. */
        const val PREVIEW_WINDOW = 50

        /** Expired rows read and deleted per transaction (MSGR-11.26-ANDROID). */
        const val BATCH_SIZE = 200
    }
}
