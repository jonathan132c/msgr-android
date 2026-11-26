package app.msgr.core.attachments

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Random

/**
 * The receive path (MSGR-5.4-ANDROID): download-url, the object GET, the digest checked BEFORE decrypting, then the
 * plaintext into the sink and Ready; a digest or tag failure marks it Failed and deletes the download and anything
 * written; a network failure leaves it Pending for the next trigger. The temporary ciphertext never survives.
 */
class AttachmentDownloaderTest {
    @TempDir
    lateinit var dir: File

    private val now = 1_700_000_000_000L
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, { now })
    private val bob = Party(BOB, relay, { now })
    private val plaintext = ByteArray(PLAIN_SIZE).also { Random(3).nextBytes(it) }

    /** The encrypted attachment store, in memory: what was opened, what is held, what was deleted. */
    private class MemorySink : AttachmentSink {
        val opened = mutableListOf<Pair<String, Int>>()
        val held = HashMap<Pair<String, Int>, ByteArrayOutputStream>()
        val deleted = mutableListOf<Pair<String, Int>>()

        override fun open(
            messageId: String,
            index: Int,
        ): OutputStream {
            opened += messageId to index
            return ByteArrayOutputStream().also { held[messageId to index] = it }
        }

        override fun delete(
            messageId: String,
            index: Int,
        ) {
            deleted += messageId to index
            held.remove(messageId to index)
        }
    }

    private val sink = MemorySink()
    private val temp: File get() = File(dir, "tmp")

    private fun uploaded(): AttachmentPointer {
        val source =
            object : AttachmentSource {
                override val size = PLAIN_SIZE.toLong()
                override val contentType = "image/jpeg"
                override val fileName: String? = null

                override fun open(): InputStream = ByteArrayInputStream(plaintext)
            }
        val result = AttachmentUploader(alice.http, alice.blobs, File(dir, "outbox")).upload(source)
        check(result is AttachmentUploadResult.Uploaded) { "upload $result" }
        return result.pointer
    }

    private fun received(pointer: AttachmentPointer): MessageRow {
        val conversation = bob.messages.directConversation(ALICE, now)
        val row =
            MessageRow(
                id = "m1",
                conversationId = conversation.id,
                senderAci = ALICE,
                sentAt = now,
                status = MessageStatus.Delivered,
                kind = MessageKind.Attachment,
                attachments = listOf(StoredAttachment(0, pointer, AttachmentState.Pending)),
            )
        check(bob.messages.insertMessage(row, incoming = true)) { "seed refused" }
        return row
    }

    private fun downloader(http: HttpTransport = bob.http) = AttachmentDownloader(
        http,
        bob.blobs,
        temp,
        sink,
        { id, index, state -> bob.messages.setAttachmentState(id, index, state) },
    )

    private fun state(): AttachmentState? = bob.messages.message("m1")?.attachments?.single()?.state

    private fun tempFiles(): List<String> = temp.list()?.toList().orEmpty()

    @Test
    fun `a good download is verified, decrypted into the sink and marked Ready`() {
        val pointer = uploaded()
        val row = received(pointer)
        val before = relay.calls.size

        val result = downloader().download(row)

        assertEquals(mapOf(0 to AttachmentState.Ready), result, "download result")
        assertEquals(AttachmentState.Ready, state(), "stored state")
        assertArrayEquals(plaintext, sink.held["m1" to 0]?.toByteArray(), "plaintext in the sink")
        assertEquals(
            listOf(
                "GET /attachments/${pointer.attachmentId}/download-url",
                "GET ${FakeRelay.BLOB_BASE}${pointer.attachmentId}",
            ),
            relay.calls.drop(before).map { "${it.method} ${it.path}" },
            "bob's calls",
        )
        assertTrue(relay.calls.drop(before).first().request.authenticated, "download-url carries the credential")
        assertEquals(emptyList<String>(), tempFiles(), "temporary ciphertext left behind")
    }

    @Test
    fun `a digest mismatch is Failed before anything is decrypted or written`() {
        val pointer = uploaded()
        val stored = checkNotNull(relay.storedBlobs[pointer.attachmentId])
        stored[stored.size / 2] = (stored[stored.size / 2].toInt() xor 1).toByte()
        val row = received(pointer)

        val result = downloader().download(row)

        assertEquals(mapOf(0 to AttachmentState.Failed), result, "download result")
        assertEquals(AttachmentState.Failed, state(), "stored state")
        assertEquals(emptyList<Pair<String, Int>>(), sink.opened, "the sink was opened for a refused digest")
        assertEquals(emptyList<String>(), tempFiles(), "the refused download was kept")
    }

    @Test
    fun `a tag failure under a matching digest is Failed and deletes what was written`() {
        val pointer = uploaded()
        val stored = checkNotNull(relay.storedBlobs[pointer.attachmentId])
        // Flip a byte in the LAST chunk, so the first chunk decrypts and is written before the tag fails.
        stored[stored.size - 20] = (stored[stored.size - 20].toInt() xor 1).toByte()
        val forged = pointer.copy(digest = MessageDigest.getInstance("SHA-256").digest(stored))
        val row = received(forged)

        val result = downloader().download(row)

        assertEquals(mapOf(0 to AttachmentState.Failed), result, "download result")
        assertEquals(AttachmentState.Failed, state(), "stored state")
        assertEquals(listOf("m1" to 0), sink.opened, "the first chunk opened the sink")
        assertEquals(listOf("m1" to 0), sink.deleted, "the partial plaintext was not deleted")
        assertTrue(sink.held.isEmpty(), "plaintext still held: ${sink.held.keys}")
        assertEquals(emptyList<String>(), tempFiles(), "the download was kept")
    }

    @Test
    fun `an object larger than its pointer allows is Failed without being stored whole`() {
        val pointer = uploaded()
        relay.storedBlobs[pointer.attachmentId] = checkNotNull(relay.storedBlobs[pointer.attachmentId]) + ByteArray(1)
        val row = received(pointer)

        val result = downloader().download(row)

        assertEquals(mapOf(0 to AttachmentState.Failed), result, "download result")
        assertEquals(emptyList<Pair<String, Int>>(), sink.opened, "the sink was opened")
        assertEquals(emptyList<String>(), tempFiles(), "the oversized download was kept")
    }

    @Test
    fun `no response leaves the attachment Pending for the next trigger`() {
        val pointer = uploaded()
        val row = received(pointer)
        val offline =
            object : HttpTransport {
                override fun execute(request: HttpRequest) = FakeRelay.offline()
            }

        val result = downloader(offline).download(row)

        assertEquals(mapOf(0 to AttachmentState.Pending), result, "download result")
        assertEquals(AttachmentState.Pending, state(), "stored state")
        assertEquals(listOf(row.id), bob.messages.pendingDownloads().map { it.id }, "still pending")
    }

    @Test
    fun `an attachment the server no longer has is Failed`() {
        val pointer = uploaded()
        relay.storedBlobs.remove(pointer.attachmentId)
        val row = received(pointer)

        val result = downloader().download(row)

        assertEquals(mapOf(0 to AttachmentState.Failed), result, "download result for a 404")
        assertEquals(AttachmentState.Failed, state(), "stored state")
    }

    @Test
    fun `only Pending attachments are fetched`() {
        val pointer = uploaded()
        val seeded = received(pointer)
        val row = seeded.copy(attachments = seeded.attachments.map { it.copy(state = AttachmentState.Ready) })
        val before = relay.calls.size

        val result = downloader().download(row)

        assertEquals(emptyMap<Int, AttachmentState>(), result, "download result")
        assertEquals(before, relay.calls.size, "requests made")
    }

    @Test
    fun `the shared pointer path still creates an encrypted sink for an empty ready chat attachment`() {
        val uploaded = uploaded()
        val encrypted = ByteArrayOutputStream()
        val sealed = AttachmentCipher().encrypt(ByteArray(0).inputStream(), encrypted, uploaded.key, uploaded.nonce)
        relay.storedBlobs[uploaded.attachmentId] = encrypted.toByteArray()
        val empty = uploaded.copy(size = 0, digest = sealed.digest)
        val result = downloader().download(received(empty))
        assertEquals(mapOf(0 to AttachmentState.Ready), result, "empty attachment state")
        assertEquals(listOf("m1" to 0), sink.opened, "empty ready attachment must have a file")
        assertEquals(0, sink.held["m1" to 0]?.size(), "empty sink size")
    }

    @Test
    fun `a pointer whose id is not a single safe path segment is Failed without any request`() {
        val pointer = uploaded().copy(attachmentId = "../../keys/count?")
        val row = received(pointer)
        val before = relay.calls.size

        val result = downloader().download(row)

        assertEquals(mapOf(0 to AttachmentState.Failed), result, "download result for a forged id")
        assertEquals(AttachmentState.Failed, state(), "stored state")
        assertEquals(emptyList<String>(), relay.calls.drop(before), "requests made for a forged id")
    }

    private companion object {
        const val PLAIN_SIZE = 1_048_576 + 4_000
        const val ALICE = "00000000-0000-4000-8000-0000000000a2"
        const val BOB = "00000000-0000-4000-8000-0000000000b2"
    }
}
