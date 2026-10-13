package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.Quote
import java.util.UUID

/**
 * Outgoing text messages and their retries (MSGR-3.6-ANDROID): a message is stored first (status sending) and sent
 * from the outbox table, so a send that fails — offline, a refused batch — is retried without the user doing
 * anything, and survives a restart.
 *
 * The schedule, as AC6 states it: a message gets five attempts in total, at +1, +2, +4, +8 and +16 s after it was
 * queued ([ATTEMPT_AT_MS]); when the fifth fails the row becomes failed. There is no extra immediate send before the
 * first attempt — that would make six. [retry] (tap to retry) re-enqueues the SAME row on the same schedule, with its
 * attempt count reset and its original sent_at, which is also the content timestamp every attempt sends — so
 * receipts and quotes keep naming the one message.
 *
 * Runs on the injected [clock]; nothing here sleeps — [runDue] returns when the next attempt is due and :app's
 * runner waits for that. Blocking and NOT thread-safe; :app serializes it with the rest of the protocol work.
 */
class Outbox(
    private val messages: MessageStore,
    private val sender: ContentSender,
    private val selfAci: String,
    private val clock: () -> Long,
) {
    /**
     * Stores a text message from this device in [conversationId] (status sending, sent_at now) and makes its first
     * attempt due at +[ATTEMPT_AT_MS][0]. Returns the stored row.
     */
    fun enqueue(
        conversationId: String,
        body: String,
        quote: Quote? = null,
    ): MessageRow {
        val now = clock()
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                senderAci = selfAci,
                sentAt = now,
                body = body,
                status = MessageStatus.Sending,
                quote = quote,
            )
        messages.insertMessage(row, incoming = false)
        messages.putOutbox(OutboxEntry(row.id, attempts = 0, nextAttemptAt = now + ATTEMPT_AT_MS.first()))
        return row
    }

    /**
     * Sends every message due at [now], in due order. Returns when the next attempt is due (epoch ms), or null when
     * the outbox is empty.
     */
    fun runDue(now: Long = clock()): Long? {
        messages.dueOutbox(now).forEach { attempt(it, now) }
        return messages.nextOutboxAttemptAt()
    }

    /** Tap to retry: a failed message goes back into the outbox on the enqueue schedule, with its attempts reset. */
    fun retry(messageId: String): Boolean {
        if (!messages.retryFailed(messageId)) return false
        messages.putOutbox(OutboxEntry(messageId, attempts = 0, nextAttemptAt = clock() + ATTEMPT_AT_MS.first()))
        return true
    }

    private fun attempt(
        entry: OutboxEntry,
        now: Long,
    ) {
        val row = messages.message(entry.messageId)
        val conversation = row?.let { messages.conversation(it.conversationId) }
        val peer = conversation?.peerAci
        if (row == null || peer == null) {
            // The message or its conversation was deleted while queued: nothing left to send it to.
            row?.let { messages.advanceStatus(it.id, MessageStatus.Failed) }
            messages.removeOutbox(entry.messageId)
            return
        }
        val content =
            Content.Text(
                timestamp = row.sentAt,
                body = row.body.orEmpty(),
                quote = row.quote,
                expireTimerSeconds = conversation.expireTimerSeconds.takeIf { it > 0 },
            )
        if (sender.send(peer, content, row.sentAt) == SendResult.Sent) {
            messages.advanceStatus(row.id, MessageStatus.Sent)
            messages.removeOutbox(row.id)
            return
        }
        // attempts = how many attempts failed before this one; this one makes it attempts + 1.
        val failures = entry.attempts + 1
        if (failures >= ATTEMPT_AT_MS.size) {
            messages.advanceStatus(row.id, MessageStatus.Failed)
            messages.removeOutbox(row.id)
        } else {
            // Spaced by the gap between the two scheduled offsets, so an on-time run lands exactly on ATTEMPT_AT_MS.
            val gap = ATTEMPT_AT_MS[failures] - ATTEMPT_AT_MS[failures - 1]
            messages.putOutbox(entry.copy(attempts = failures, nextAttemptAt = now + gap))
        }
    }

    /** The attempt schedule. */
    companion object {
        /** When attempt n (1-based) runs, measured from enqueue (or retry): +1, +2, +4, +8, +16 s. Five attempts. */
        val ATTEMPT_AT_MS: List<Long> = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)
    }
}
