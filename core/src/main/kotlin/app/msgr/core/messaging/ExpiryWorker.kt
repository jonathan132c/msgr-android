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
 * Files go before rows: a crash between the two leaves rows whose files are gone, which the next run deletes, rather
 * than files no row names any more. [deleteFiles] gets each expired row with its attachments; :app removes its
 * encrypted copies (and any outbox ciphertext) from the attachment store.
 *
 * Blocking and NOT thread-safe; every store call is one call on the store's own writer.
 */
class ExpiryWorker(
    private val messages: MessageStore,
    private val selfAci: String,
    private val clock: () -> Long,
    private val deleteFiles: (MessageRow) -> Unit = {},
    private val logger: Logger? = null,
) {
    /**
     * Deletes everything due at [now] and rewrites the previews it changed. Returns the earliest expire_at left (epoch
     * ms), or null when no stored message expires.
     */
    fun runOnce(now: Long = clock()): Long? {
        val expired = messages.expiredMessages(now)
        if (expired.isNotEmpty()) {
            expired.forEach(deleteFiles)
            messages.deleteMessages(expired.map { it.id })
            expired.map { it.conversationId }.distinct().forEach(::rewritePreview)
            logger?.info(TAG, "messages_expired")
        }
        return nextDueAt()
    }

    /** The earliest expire_at stored, or null: when [runOnce] next has work. */
    fun nextDueAt(): Long? = messages.earliestExpireAt()

    /**
     * Rewrites [conversationId]'s preview from its newest message that has one (MessagePreview — a timer change or a
     * safety-number notice never does); none left clears it. Only the newest [PREVIEW_WINDOW] rows are read, and the
     * whole history only when every one of them is preview-less.
     */
    private fun rewritePreview(conversationId: String) {
        val conversation = messages.conversation(conversationId) ?: return
        val newest: (List<MessageRow>) -> MessagePreviewLine? = { rows ->
            rows.asReversed().firstNotNullOfOrNull { row ->
                MessagePreview.of(row, if (row.senderAci == selfAci) null else conversation.title)
            }
        }
        val window = messages.latestMessages(conversationId, PREVIEW_WINDOW)
        val preview =
            newest(window) ?: if (window.size < PREVIEW_WINDOW) null else newest(messages.messages(conversationId))
        messages.setPreview(conversationId, preview)
    }

    private companion object {
        const val TAG = "msgr.expiry"

        /** Rows read to find the newest preview; a full window of preview-less rows falls back to the history. */
        const val PREVIEW_WINDOW = 50
    }
}
