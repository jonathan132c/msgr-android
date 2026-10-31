package app.msgr.core.messaging

import app.msgr.core.chatlist.MessagePreviewLine
import app.msgr.core.chatlist.PreviewKind
import app.msgr.core.content.AttachmentPointer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The local deletion job (MSGR-5.2-ANDROID AC2) over the in-memory store on a pinned clock: due rows go with their
 * files, the preview is rewritten from what is left, and the next due time is the earliest expire_at still stored.
 */
class ExpiryWorkerTest {
    private var now = T0
    private val store = InMemoryMessageStore()
    private val deletedFiles = mutableListOf<MessageRow>()
    private val worker = ExpiryWorker(store, SELF, { now }, deletedFiles::add)
    private val conversation =
        store.directConversation(MARA, T0).also { store.putConversation(it.copy(title = "Mara Okafor")) }

    private fun insert(
        id: String,
        sentAt: Long,
        body: String,
        expireAt: Long?,
        attachments: List<StoredAttachment> = emptyList(),
    ): MessageRow {
        val row =
            MessageRow(
                id = id,
                conversationId = conversation.id,
                senderAci = SELF,
                sentAt = sentAt,
                body = body,
                status = MessageStatus.Sent,
                expireAt = expireAt,
                expireTimerSeconds = if (expireAt == null) 0 else 30,
                kind = if (attachments.isEmpty()) MessageKind.Text else MessageKind.Attachment,
                attachments = attachments,
            )
        store.insertMessage(row, incoming = false)
        return row
    }

    @Test
    fun `a row due in 1 s is gone 2 s later with its files, its body leaves the preview, a row 10 s out survives`() {
        val survivor = insert("survivor", T0 + 1, "see you at six", expireAt = now + 10_000)
        val photo = StoredAttachment(0, pointer(), AttachmentState.Ready, outboxFile = "outbox-1")
        insert("secret", T0 + 2, "the gate code is 4471", expireAt = now + 1_000, attachments = listOf(photo))
        val doomed = insert("doomed", T0 + 3, "the gate code is 4471", expireAt = now + 1_000)
        assertEquals("the gate code is 4471", store.conversation(conversation.id)?.previewText, "preview before")

        now += 2_000
        val nextDue = worker.runOnce()

        assertNull(store.message(doomed.id), "the due text row is still stored")
        assertNull(store.message("secret"), "the due attachment row is still stored")
        assertEquals(listOf(survivor.id), store.messages(conversation.id).map { it.id }, "rows left")
        val after = checkNotNull(store.conversation(conversation.id))
        assertFalse(after.previewText.orEmpty().contains("4471"), "preview holds the body: '${after.previewText}'")
        assertEquals("see you at six", after.previewText, "preview after")
        assertEquals(PreviewKind.Text.sql, after.previewKind, "preview kind after")
        assertEquals(listOf("secret", "doomed"), deletedFiles.map { it.id }, "rows whose files were deleted")
        assertEquals(listOf(photo), deletedFiles.first().attachments, "attachments handed to the file deleter")
        assertEquals(survivor.expireAt, nextDue, "next due")
    }

    @Test
    fun `nothing due deletes nothing and reports the earliest expire_at`() {
        insert("later", T0 + 1, "later", expireAt = now + 10_000)
        insert("never", T0 + 2, "never", expireAt = null)

        val nextDue = worker.runOnce()

        assertEquals(listOf("later", "never"), store.messages(conversation.id).map { it.id }, "rows left")
        assertEquals("never", store.conversation(conversation.id)?.previewText, "preview untouched")
        assertEquals(now + 10_000, nextDue, "next due")
        assertEquals(emptyList<MessageRow>(), deletedFiles, "files deleted")
    }

    @Test
    fun `an unread incoming timed row never expires, and the last row going clears the preview`() {
        val unread =
            MessageRow(
                id = "unread",
                conversationId = conversation.id,
                senderAci = MARA,
                sentAt = T0 + 1,
                body = "read me first",
                status = MessageStatus.Delivered,
                expireTimerSeconds = 30,
            )
        store.insertMessage(unread, incoming = true)
        insert("mine", T0 + 2, "mine", expireAt = now + 1_000)

        now += 60_000
        val first = worker.runOnce()

        assertEquals(listOf("unread"), store.messages(conversation.id).map { it.id }, "rows left after the first run")
        assertEquals("read me first", store.conversation(conversation.id)?.previewText, "preview from the incoming row")
        assertNull(first, "next due while the only timed row is unread")

        store.markIncomingRead(conversation.id, MARA, now)
        assertEquals(now + 30_000, worker.nextDueAt(), "next due once read")
        now += 30_000
        val second = worker.runOnce()

        assertEquals(emptyList<String>(), store.messages(conversation.id).map { it.id }, "rows left after run two")
        val after = checkNotNull(store.conversation(conversation.id))
        assertNull(after.previewText, "preview after the last row expired: '${after.previewText}'")
        assertNull(second, "next due with nothing left")
    }

    /**
     * MSGR-5.14-ANDROID AC4: a received GIF's countdown starts when it is read; when the timer runs out the expiry job
     * hands the row to the file deleter exactly like a photo's, and the stand-in for the encrypted attachment store
     * (keyed like filesDir/attachments/<messageId>/<index>, cleared the way :app's deleteExpired clears it) no longer
     * holds its ciphertext. One millisecond before, nothing is deleted; a GIF whose timer has longer to run survives.
     */
    @Test
    fun `an expiring timer removes a GIF's stored ciphertext the same way as a photo's, and not a tick early`() {
        val storedFiles = mutableMapOf<String, ByteArray>()
        val gifWorker =
            ExpiryWorker(store, SELF, { now }, { row ->
                deletedFiles += row
                storedFiles.keys.removeAll { it.startsWith("${row.id}/") }
            })
        fun incoming(
            id: String,
            contentType: String,
            timerSeconds: Int,
        ) {
            val attachment = StoredAttachment(0, pointer(contentType), AttachmentState.Ready)
            val row =
                MessageRow(
                    id = id,
                    conversationId = conversation.id,
                    senderAci = MARA,
                    sentAt = T0 + storedFiles.size,
                    body = null,
                    status = MessageStatus.Delivered,
                    expireTimerSeconds = timerSeconds,
                    kind = MessageKind.Attachment,
                    attachments = listOf(attachment),
                )
            store.insertMessage(row, incoming = true)
            storedFiles["$id/0"] = ByteArray(16) { it.toByte() }
        }
        incoming("gif", "image/gif", timerSeconds = 30)
        incoming("photo", "image/jpeg", timerSeconds = 30)
        incoming("later-gif", "image/gif", timerSeconds = 60)
        store.markIncomingRead(conversation.id, MARA, now)
        val expireAt = now + 30_000
        assertEquals(expireAt, store.message("gif")?.expireAt, "the GIF's expire_at once read")

        now = expireAt - 1
        gifWorker.runOnce()
        assertEquals(setOf("gif/0", "photo/0", "later-gif/0"), storedFiles.keys, "stored files one tick early")
        assertEquals(emptyList<MessageRow>(), deletedFiles, "rows handed to the file deleter one tick early")

        now = expireAt
        gifWorker.runOnce()

        assertNull(store.message("gif"), "the expired GIF row is still stored")
        assertNull(store.message("photo"), "the expired photo row is still stored")
        assertEquals(setOf("later-gif/0"), storedFiles.keys, "stored files after the timer ran out")
        assertEquals(setOf("gif", "photo"), deletedFiles.map { it.id }.toSet(), "rows handed to the file deleter")
        val gifRow = deletedFiles.single { it.id == "gif" }
        assertEquals("image/gif", gifRow.attachments.single().pointer.contentType, "the GIF's attachment handed over")
        assertEquals(listOf("later-gif"), store.messages(conversation.id).map { it.id }, "rows left")
    }

    /**
     * MSGR-11.26-ANDROID: a backlog bigger than one batch is read and deleted in bounded batches, yet one run still
     * deletes all of it; the previews of every touched conversation are written in ONE call, and each conversation is
     * reported once to the notification hook.
     */
    @Test
    fun `a backlog of 7 due rows goes in batches of 3 within one run, with one preview write and one hook per chat`() {
        val recording = RecordingStore(store)
        val other =
            store.directConversation(OTHER, T0).also { store.putConversation(it.copy(title = "Ola Berg")) }
        val expiredChats = mutableListOf<String>()
        val batched = ExpiryWorker(recording, SELF, { now }, deletedFiles::add, null, expiredChats::add, batchSize = 3)
        insert("survivor", T0, "see you at six", expireAt = null)
        (1..7).forEach { i ->
            val chat = if (i % 2 == 0) other.id else conversation.id
            val row = MessageRow("due-$i", chat, SELF, T0 + i, body = "secret $i", expireAt = now)
            store.insertMessage(row, incoming = false)
        }

        now += 1
        val nextDue = batched.runOnce()

        assertEquals(listOf(3, 3, 1), recording.batchSizes, "rows per expiry read")
        assertTrue(recording.limits.all { it == 3 }, "limits asked: ${recording.limits}")
        assertEquals(listOf("survivor"), store.messages(conversation.id).map { it.id }, "rows left in the first chat")
        assertEquals(emptyList<String>(), store.messages(other.id).map { it.id }, "rows left in the second chat")
        assertEquals(7, deletedFiles.size, "rows whose files were deleted")
        assertEquals(1, recording.previewWrites.size, "preview writes: ${recording.previewWrites}")
        assertEquals(0, recording.singlePreviewWrites, "single-conversation preview writes")
        assertEquals(
            mapOf(conversation.id to "see you at six", other.id to null),
            recording.previewWrites.single().mapValues { it.value?.text },
            "previews written",
        )
        assertEquals(listOf(conversation.id, other.id).sorted(), expiredChats.sorted(), "conversations reported")
        assertNull(nextDue, "next due")
    }

    /**
     * MSGR-11.26-ANDROID: with more than one window of preview-less rows on top, the preview is found by paging back,
     * never by reading the whole history in one call.
     */
    @Test
    fun `the preview behind 120 timer rows is found page by page, never by reading the whole history`() {
        val recording = RecordingStore(store)
        val pagedWorker = ExpiryWorker(recording, SELF, { now }, deletedFiles::add)
        insert("oldest", T0, "the last words", expireAt = null)
        (1..120).forEach { i ->
            store.insertMessage(
                MessageRow("timer-$i", conversation.id, SELF, T0 + i, body = "30", kind = MessageKind.TimerUpdate),
                incoming = false,
            )
        }
        insert("doomed", T0 + 500, "gone soon", expireAt = now + 1_000)

        now += 2_000
        pagedWorker.runOnce()

        assertEquals("the last words", store.conversation(conversation.id)?.previewText, "preview after")
        assertEquals(0, recording.wholeHistoryReads, "whole-history reads")
        assertTrue(recording.pageSizes.all { it <= 50 }, "rows per page: ${recording.pageSizes}")
        assertEquals(listOf(50, 50, 21), recording.pageSizes, "pages read")
    }

    /** Counts what [ExpiryWorker] asks of the store; everything else passes straight through to [inner]. */
    private class RecordingStore(
        private val inner: MessageStore,
    ) : MessageStore by inner {
        val limits = mutableListOf<Int>()
        val batchSizes = mutableListOf<Int>()
        val pageSizes = mutableListOf<Int>()
        val previewWrites = mutableListOf<Map<String, MessagePreviewLine?>>()
        var singlePreviewWrites = 0
        var wholeHistoryReads = 0

        override fun expiredMessages(
            now: Long,
            limit: Int,
        ): List<MessageRow> = inner.expiredMessages(now, limit).also {
            limits += limit
            batchSizes += it.size
        }

        override fun olderMessages(
            conversationId: String,
            skip: Int,
            limit: Int,
        ): List<MessageRow> = inner.olderMessages(conversationId, skip, limit).also { pageSizes += it.size }

        override fun messages(conversationId: String): List<MessageRow> {
            wholeHistoryReads++
            return inner.messages(conversationId)
        }

        override fun setPreview(
            conversationId: String,
            preview: MessagePreviewLine?,
        ) {
            singlePreviewWrites++
            inner.setPreview(conversationId, preview)
        }

        override fun setPreviews(previews: Map<String, MessagePreviewLine?>) {
            previewWrites += previews
            inner.setPreviews(previews)
        }
    }

    private fun pointer(contentType: String = "image/jpeg") = AttachmentPointer(
        attachmentId = "att-1",
        key = ByteArray(32) { 1 },
        nonce = ByteArray(12) { 2 },
        digest = ByteArray(32) { 3 },
        size = 2_048,
        contentType = contentType,
    )

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val MARA = "00000000-0000-4000-8000-0000000000b0"
        const val OTHER = "00000000-0000-4000-8000-0000000000c0"
    }
}
