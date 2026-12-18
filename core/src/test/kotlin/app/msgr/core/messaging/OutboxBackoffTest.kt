package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.screenshots.InMemoryScreenshotPolicyStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The outbox schedule on a pinned clock (MSGR-3.6-ANDROID AC6): five attempts in total, at +1, +2, +4, +8 and +16 s
 * after enqueue; when the fifth fails the row is failed. The test drives time itself — each runDue at exactly the
 * due time it was told, and once 1 ms before it — so nothing sleeps.
 */
class OutboxBackoffTest {
    private var now = T0
    private val store = InMemoryMessageStore()
    private val attempts = mutableListOf<Pair<Long, Content>>()

    /** Every outbox file name the outbox asked :app to delete (MSGR-11.22-ANDROID). */
    private val deletedFiles = mutableListOf<String>()
    private var answer: SendResult = SendFailure.NetworkUnavailable

    /** How long each send takes on the test clock: 0 (the pinned default) or a slow relay. */
    private var sendTakes = 0L
    private val screenshots = InMemoryScreenshotPolicyStore()
    private val outbox =
        Outbox(
            store,
            { _, content, _ ->
                attempts += now to content
                now += sendTakes
                answer
            },
            SELF,
            { now },
            screenshots,
            deleteOutboxFile = { name -> deletedFiles += name },
        )
    private val conversation = ConversationRow(id = "c1", peerAci = PEER, title = "Mara Okafor")

    init {
        store.putConversation(conversation)
    }

    /** Runs the outbox at each due time it reports until it is empty; returns how many runs that took. */
    private fun runUntilEmpty(): Int {
        var runs = 0
        var next: Long? = outbox.runDue()
        while (next != null) {
            check(runs < 20) { "outbox never emptied" }
            // Nothing is sent before it is due.
            now = next - 1
            val before = attempts.size
            outbox.runDue()
            assertEquals(before, attempts.size, "an attempt ran 1 ms before it was due")
            now = next
            next = outbox.runDue()
            runs++
        }
        return runs
    }

    @Test
    fun `five failed attempts come at +1, +2, +4, +8 and +16 s and leave the row failed`() {
        val row = outbox.enqueue(conversation.id, "hello")

        assertEquals(T0 + 1_000L, outbox.runDue(), "first attempt due")
        assertEquals(0, attempts.size, "an attempt ran at enqueue time")
        runUntilEmpty()

        val times = attempts.map { it.first - T0 }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L), times, "attempt offsets from enqueue")
        assertEquals(5, attempts.size, "attempts made")
        assertEquals(MessageStatus.Failed, store.message(row.id)?.status, "status after five failed attempts")
        assertNull(store.outbox(row.id), "a failed row stayed in the outbox")

        now += 60_000
        assertNull(outbox.runDue(), "the outbox still has work")
        assertEquals(5, attempts.size, "a failed row was attempted again")
    }

    @Test
    fun `the fourth attempt failing leaves the row sending, due at +16 s`() {
        val row = outbox.enqueue(conversation.id, "hello")
        listOf(1_000L, 2_000L, 4_000L, 8_000L).forEach {
            now = T0 + it
            outbox.runDue()
        }

        assertEquals(4, attempts.size, "attempts made")
        assertEquals(MessageStatus.Sending, store.message(row.id)?.status, "status after four failed attempts")
        assertEquals(OutboxEntry(row.id, 4, T0 + 16_000L), store.outbox(row.id), "outbox entry before the fifth")
    }

    /**
     * MSGR-11.18-ANDROID: a send that hangs longer than the gap must not be retried the moment it fails — the next
     * attempt is a full gap after the failure, so a hanging relay cannot turn five attempts into a burst.
     */
    @Test
    fun `a slow failing send is retried a full gap after it failed, not at once`() {
        sendTakes = 5_000L
        val row = outbox.enqueue(conversation.id, "hello")
        now = T0 + 1_000L

        val next = outbox.runDue()

        assertEquals(OutboxEntry(row.id, 1, T0 + 6_000L + 1_000L), store.outbox(row.id), "entry after a slow failure")
        assertTrue(checkNotNull(next) > now, "the next attempt is due at $next, not after the failure at $now")
    }

    @Test
    fun `retry re-enqueues the same row with its original sent_at, and success marks it sent`() {
        val row = outbox.enqueue(conversation.id, "hello")
        runUntilEmpty()
        now = T0 + 120_000
        answer = SendResult.Sent

        assertTrue(outbox.retry(row.id), "retry refused a failed row")
        val queued = store.outbox(row.id)
        assertEquals(OutboxEntry(row.id, 0, now + 1_000L), queued, "outbox entry after retry")
        assertEquals(MessageStatus.Sending, store.message(row.id)?.status, "status after retry")
        now += 1_000L
        outbox.runDue()

        val last = attempts.last().second as Content.Text
        assertEquals(T0, last.timestamp, "the retried content timestamp")
        assertEquals("hello", last.body, "the retried body")
        val stored = checkNotNull(store.message(row.id))
        assertEquals(T0, stored.sentAt, "sent_at after retry")
        assertEquals(MessageStatus.Sent, stored.status, "status after a successful retry")
        assertEquals(1, store.messages(conversation.id).size, "retry made a second row")
        assertNull(store.outbox(row.id), "a sent row stayed in the outbox")
    }

    @Test
    fun `retry refuses a row that has not failed`() {
        val row = outbox.enqueue(conversation.id, "hello")

        assertEquals(false, outbox.retry(row.id), "retry accepted a sending row")
    }

    @Test
    fun `the chat's timer travels with the message`() {
        store.putConversation(conversation.copy(expireTimerSeconds = 604_800))
        answer = SendResult.Sent

        outbox.enqueue(conversation.id, "hello")
        now += 1_000L
        outbox.runDue()

        val sent = attempts.single().second as Content.Text
        assertEquals(604_800, sent.expireTimerSeconds, "expireTimerSeconds sent")
    }

    /**
     * MSGR-11.22-ANDROID: a send that ends Failed no longer leaves its encrypted outbox files behind. A retry sends
     * only the pointer (the ciphertext is already in the object store), so nothing reads them again.
     */
    @Test
    fun `an attachment message that fails five times has its outbox files deleted`() {
        val row = enqueuePhotos()

        runUntilEmpty()

        assertEquals(MessageStatus.Failed, store.message(row.id)?.status, "status after five failed attempts")
        assertEquals(listOf("out-0", "out-1"), deletedFiles, "outbox files deleted after the last failure")
    }

    @Test
    fun `an attachment message whose conversation lost its peer has its outbox files deleted`() {
        val row = enqueuePhotos()
        store.putConversation(conversation.copy(peerAci = null))
        now += 1_000L

        outbox.runDue()

        assertEquals(0, attempts.size, "an attempt was sent with no peer")
        assertEquals(MessageStatus.Failed, store.message(row.id)?.status, "status with no peer")
        assertEquals(listOf("out-0", "out-1"), deletedFiles, "outbox files deleted when the peer is gone")
    }

    @Test
    fun `a failure before the last attempt keeps the outbox files`() {
        enqueuePhotos()
        now += 1_000L

        outbox.runDue()

        assertEquals(emptyList<String>(), deletedFiles, "outbox files deleted while attempts remain")
    }

    private fun enqueuePhotos(): MessageRow = outbox.enqueueAttachment(
        conversation.id,
        MessageKind.Attachment,
        List(2) { i -> StoredAttachment(i, pointer(i), AttachmentState.Ready, "out-$i") },
    )

    private fun pointer(index: Int) = AttachmentPointer(
        attachmentId = "a$index",
        key = ByteArray(KEY_BYTES),
        nonce = ByteArray(NONCE_BYTES),
        digest = ByteArray(DIGEST_BYTES),
        size = 10L,
        contentType = "image/jpeg",
    )

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val PEER = "00000000-0000-4000-8000-0000000000b0"
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val DIGEST_BYTES = 32
    }
}
