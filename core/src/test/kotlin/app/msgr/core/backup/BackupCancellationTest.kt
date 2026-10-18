package app.msgr.core.backup

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.29-ANDROID: a cancelled backup releases msgr.db's single writer at the next page boundary, ends as
 * [BackupFailure.Cancelled] with no temp file, no buffer still out and no partial upload, and leaves the store usable —
 * a probe write completes on the writer and the next backup runs to completion. Over [FakeBackupServer] and
 * [SingleWriterAccess]; the cancel token flips inside the access's between-holds hook, so the boundary is exact.
 */
class BackupCancellationTest {
    @TempDir
    lateinit var workDir: File

    private val keys = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { (it + 17).toByte() }).derive()
    private val server = FakeBackupServer { NOW }

    private fun client(buffers: BackupBuffers = BackupBuffers.Unaccounted) = BackupClient(
        server,
        server,
        keys,
        workDir,
        { NOW },
        archive = BackupArchive(buffers = buffers),
    )

    private fun seeded(attachments: Int = 0): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        repeat(MESSAGES) { i ->
            val row = MessageRow("t$i", CONVERSATION, PEER, T0 + i, body = "text $i", status = MessageStatus.Read)
            check(store.insertMessage(row, incoming = true)) { "insert $i" }
        }
        repeat(attachments) { i ->
            val pointer =
                AttachmentPointer(
                    attachmentId = "att-$i",
                    key = ByteArray(32) { 1 },
                    nonce = ByteArray(12) { 2 },
                    digest = ByteArray(32) { 3 },
                    size = PHOTO_BYTES.toLong(),
                    contentType = "image/jpeg",
                )
            val row =
                MessageRow(
                    "a$i",
                    CONVERSATION,
                    SELF,
                    T0 + MESSAGES + i,
                    status = MessageStatus.Sent,
                    kind = MessageKind.Attachment,
                    attachments = listOf(StoredAttachment(0, pointer, AttachmentState.Ready)),
                )
            check(store.insertMessage(row, incoming = false)) { "insert a$i" }
        }
        return store
    }

    private fun media(count: Int) = FakeBackupServer.Media(
        (0 until count).associate { ("a$it" to 0) to ByteArray(PHOTO_BYTES) { b -> b.toByte() } },
    )

    private fun leftovers(): List<String> = workDir.listFiles().orEmpty().map { it.name }

    private fun probe(access: SingleWriterAccess): Boolean {
        val row = MessageRow("probe", CONVERSATION, PEER, T0 + 10_000, body = "after", status = MessageStatus.Delivered)
        return access.write { it.insertMessage(row, incoming = true) }.within()
    }

    @Test
    fun `a cancellation at a page boundary releases the store and leaves no file, buffer or request`() {
        val store = seeded()
        val cancel = AtomicBoolean(false)
        val buffers = BackupMemoryBudgetTest.CountingBuffers()
        SingleWriterAccess(store) { hold -> if (hold == CANCEL_AT) cancel.set(true) }.use { access ->
            val result = client(buffers).backUp(access, BackupTier.Free, cancelled = cancel::get)

            assertEquals(BackupFailure.Cancelled, result, "result $result")
            assertEquals(CANCEL_AT, access.holds.get(), "store holds opened after the cancel was observed")
            assertFalse(access.holding, "a store hold is still open")
            assertEquals(emptyList<String>(), leftovers(), "temporary files left")
            assertEquals(0L, buffers.liveBytes, "archive buffers not given back")
            assertEquals(emptyList<String>(), server.calls.map { it.path }, "requests after the cancellation")
            assertEquals(emptyList<String>(), server.blobCalls, "object-store calls after the cancellation")
            assertTrue(probe(access), "a message write after the cancellation was refused")

            cancel.set(false)
            val next = client().backUp(access, BackupTier.Free, cancelled = cancel::get)
            assertTrue(next is BackupResult.Success, "the next backup $next")
        }
        val archive = checkNotNull(server.archiveOf(keys)) { "the next backup stored no archive" }
        assertTrue(archive.isNotEmpty(), "an empty archive was stored")
    }

    @Test
    fun `a cancellation seen after sealing but before the first request uploads nothing`() {
        val store = seeded()
        // Count the token's checks in a clean run; the last one is the check before register.
        val checks = AtomicInteger()
        SingleWriterAccess(seeded()).use { access ->
            val other = FakeBackupServer { NOW }
            val clean = BackupClient(other, other, keys, workDir, { NOW })
            val cleanRun = clean.backUp(access, BackupTier.Free, cancelled = { checks.incrementAndGet() < 0 })
            check(cleanRun is BackupResult.Success) { "the clean run $cleanRun" }
        }
        val seen = AtomicInteger()
        SingleWriterAccess(store).use { access ->
            val lastCheck = checks.get()
            val result = client().backUp(access, BackupTier.Free, cancelled = { seen.incrementAndGet() >= lastCheck })

            assertEquals(BackupFailure.Cancelled, result, "result $result")
            assertEquals(checks.get(), seen.get(), "checks before the cancellation was honoured")
            assertEquals(emptyList<String>(), server.calls.map { it.path }, "requests after the cancellation")
            assertEquals(emptyList<String>(), server.blobCalls, "object-store calls after the cancellation")
            assertEquals(emptyList<String>(), leftovers(), "temporary files left")
            assertTrue(probe(access), "a message write after the cancellation was refused")
        }
    }

    @Test
    fun `a cancellation during the paid media leg stops further uploads and leaves no media temp file`() {
        val store = seeded(attachments = 3)
        val client = client()
        check(client.register() is BackupResult.Success)
        check(client.setTier(BackupTier.Paid) is BackupResult.Success)
        val mediaPuts = { server.blobCalls.count { it.contains("/media/") } }
        SingleWriterAccess(store).use { access ->
            val result = client.backUp(access, BackupTier.Paid, media(3), cancelled = { mediaPuts() >= 1 })

            assertEquals(BackupFailure.Cancelled, result, "result $result")
            assertEquals(1, mediaPuts(), "media uploads after the cancellation: ${server.blobCalls}")
            assertEquals(1, server.callsTo(BackupClient.MEDIA_UPLOAD_URL_PATH).size, "media upload-url requests")
            assertEquals(emptyList<String>(), leftovers(), "temporary files left")
            assertTrue(store.isMediaBackedUp("att-0"), "the upload that landed was not recorded")
            assertFalse(store.isMediaBackedUp("att-1"), "a media copy uploaded after the cancellation")
            assertTrue(probe(access), "a message write after the cancellation was refused")

            val next = client.backUp(access, BackupTier.Paid, media(3))
            assertEquals(2, (next as? BackupResult.Success)?.value?.mediaUploaded, "the next run $next")
        }
    }

    private companion object {
        const val NOW = 1_760_000_000_000L
        const val T0 = 1_700_000_000_000L
        const val MESSAGES = 40
        const val CANCEL_AT = 12
        const val PHOTO_BYTES = 3_000
        const val CONVERSATION = "conv-ana"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
    }
}
