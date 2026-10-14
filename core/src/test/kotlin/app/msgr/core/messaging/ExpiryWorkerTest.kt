package app.msgr.core.messaging

import app.msgr.core.chatlist.PreviewKind
import app.msgr.core.content.AttachmentPointer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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

    private fun pointer() = AttachmentPointer(
        attachmentId = "att-1",
        key = ByteArray(32) { 1 },
        nonce = ByteArray(12) { 2 },
        digest = ByteArray(32) { 3 },
        size = 2_048,
        contentType = "image/jpeg",
    )

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val MARA = "00000000-0000-4000-8000-0000000000b0"
    }
}
