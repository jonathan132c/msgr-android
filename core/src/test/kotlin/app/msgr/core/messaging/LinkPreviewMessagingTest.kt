package app.msgr.core.messaging

import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSink
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.backup.BackupArchive
import app.msgr.core.backup.BackupRecord
import app.msgr.core.backup.BackupTier
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.content.LinkPreview
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/**
 * Link previews end to end between two parties (MSGR-5.12-ANDROID) over [FakeRelay]: real libsignal sessions, the
 * real outbox, receiver, uploader and downloader. The receiving side's ONLY network traffic is the relay's own
 * attachment routes — the recorded [FakeRelay.calls] are the signal, so a receiver that fetched the linked site (or
 * a third-party image host) would show up as a request the relay never served.
 */
class LinkPreviewMessagingTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)

    @TempDir
    lateinit var temp: File

    /** Bob already talks to Alice, so her text is acknowledged at once (not a message request). */
    private fun conversation(): String {
        bob.messages.directConversation(ALICE, now)
        return alice.messages.directConversation(BOB, now).id
    }

    private fun Party.sendQueued(after: Long = Outbox.ATTEMPT_AT_MS.first()) {
        outbox.runDue(now + after)
    }

    /** Alice uploads a thumbnail exactly as the generator does: an ordinary encrypted attachment. */
    private fun uploadThumbnail(): AttachmentUploadResult.Uploaded {
        val uploader = AttachmentUploader(alice.http, alice.blobs, File(temp, "outbox"))
        val result = uploader.upload(JpegSource(JPEG), AttachmentOptions(width = 600, height = 315))
        return checkNotNull(result as? AttachmentUploadResult.Uploaded) { "thumbnail upload gave $result" }
    }

    @Test
    fun `a previewed text arrives with its card and its thumbnail comes from the relay only`() {
        val conversation = conversation()
        val thumbnail = uploadThumbnail()
        val preview = LinkPreview(URL, TITLE, DESCRIPTION, thumbnail.pointer)
        val callsBeforeBob = relay.calls.size

        val sent = alice.outbox.enqueue(conversation, "Agenda: $URL", null, preview, thumbnail.outboxFileName)
        alice.sendQueued()
        val got = bob.pump()

        assertTrue(got.single() is ReceiveResult.Stored, "bob processed the text as $got")
        val row = bob.messages.messages(bob.messages.directConversation(ALICE, now).id).single()
        assertEquals("Agenda: $URL", row.body, "the body is intact")
        assertEquals(StoredLinkPreview(URL, TITLE, DESCRIPTION, 0), row.linkPreview, "stored preview")
        assertEquals(listOf(StoredAttachment(0, thumbnail.pointer, AttachmentState.Pending)), row.attachments, "thumb")
        assertEquals(StoredLinkPreview(URL, TITLE, DESCRIPTION, 0), sent.linkPreview, "alice's own row")

        val sink = MemorySink()
        val downloader =
            AttachmentDownloader(bob.http, bob.blobs, File(temp, "download"), sink, { id, index, state ->
                bob.messages.setAttachmentState(id, index, state)
            })
        val states = downloader.download(row)

        assertEquals(mapOf(0 to AttachmentState.Ready), states, "thumbnail download")
        assertTrue(JPEG.contentEquals(sink.stored[row.id to 0]), "the decrypted thumbnail differs")
        val bobCalls = relay.calls.drop(callsBeforeBob).filter { it.callerAci == BOB }
        val allowed = setOf("/attachments/${thumbnail.pointer.attachmentId}/download-url")
        bobCalls.forEach { call ->
            val relayRoute = call.path in allowed ||
                call.path.startsWith(FakeRelay.BLOB_BASE) ||
                call.path.startsWith("/messages") ||
                call.path.startsWith("/keys")
            assertTrue(relayRoute, "bob made a request outside the relay: $call")
            assertFalse("example.com" in call.path, "bob contacted the linked site: $call")
        }
        assertTrue(bobCalls.any { it.path.startsWith(FakeRelay.BLOB_BASE) }, "the thumbnail never came from the relay")
    }

    @Test
    fun `the relay sees only ciphertext - no url, title or description on the wire`() {
        val conversation = conversation()
        val thumbnail = uploadThumbnail()
        alice.outbox.enqueue(
            conversation,
            "Agenda: $URL",
            null,
            LinkPreview(URL, TITLE, DESCRIPTION, thumbnail.pointer),
        )
        alice.sendQueued()

        val wire = relay.putsFrom(ALICE, BOB).flatMap { it.messages }.map { Base64.getDecoder().decode(it.content) }
        val blob = checkNotNull(relay.storedBlobs[thumbnail.pointer.attachmentId])

        assertTrue(wire.isNotEmpty(), "nothing was sent")
        listOf(URL, TITLE, DESCRIPTION, "linkPreview").forEach { secret ->
            val needle = secret.toByteArray()
            wire.forEach { assertFalse(it.containsSequence(needle), "the envelope carries '$secret'") }
            assertFalse(blob.containsSequence(needle), "the blob carries '$secret'")
        }
        assertFalse(blob.containsSequence(JPEG), "the thumbnail blob is not ciphertext")
    }

    @Test
    fun `a preview whose url is not in the body is dropped and nothing is downloaded`() {
        conversation()
        val evil = LinkPreview("https://evil.example/x", "Click", image = POINTER)
        val forged = Content.Text(now, "no links here", linkPreview = evil)

        alice.sender.send(BOB, forged, now)
        val got = bob.pump()

        assertTrue(got.single() is ReceiveResult.Stored, "bob processed it as $got")
        val row = bob.messages.messages(bob.messages.directConversation(ALICE, now).id).single()
        assertEquals("no links here", row.body, "the text still arrives")
        assertEquals(null, row.linkPreview, "a forged preview was stored")
        assertTrue(row.attachments.isEmpty(), "a forged thumbnail was queued: ${row.attachments}")
        assertTrue(bob.messages.pendingDownloads().isEmpty(), "something is pending download")
        val lines = bob.logger.lines
        assertTrue(lines.any { "link_preview_not_in_body_dropped" in it }, "no drop event: $lines")
        assertFalse(lines.any { "evil" in it || "Click" in it }, "content reached a log: $lines")
    }

    @Test
    fun `the url must match a body link exactly - another case or a trailing dot is dropped`() {
        conversation()
        listOf("https://EXAMPLE.com/agenda", "https://example.com/agenda.").forEachIndexed { index, url ->
            now += 1_000
            alice.sender.send(BOB, Content.Text(now, "see $URL.", linkPreview = LinkPreview(url, "t")), now)
            bob.pump()

            val row = bob.messages.messages(bob.messages.directConversation(ALICE, now).id)[index]
            assertEquals(null, row.linkPreview, "kept a preview for $url")
        }
    }

    @Test
    fun `a failed first attempt is retried with the identical preview`() {
        val conversation = conversation()
        relay.scriptPutMessages({ FakeRelay.offline() })

        alice.outbox.enqueue(conversation, "see $URL", null, LinkPreview(URL, TITLE))
        alice.sendQueued()
        assertTrue(bob.pump().isEmpty(), "the offline attempt delivered something")
        alice.sendQueued(after = Outbox.ATTEMPT_AT_MS[1])
        bob.pump()

        val row = bob.messages.messages(bob.messages.directConversation(ALICE, now).id).single()
        assertEquals(StoredLinkPreview(URL, TITLE), row.linkPreview, "the retry's preview")
    }

    @Test
    fun `a draft sent without a loaded preview carries no linkPreview at all`() {
        val conversation = conversation()

        val sent = alice.outbox.enqueue(conversation, "see $URL")
        alice.sendQueued()
        bob.pump()

        val row = bob.messages.messages(bob.messages.directConversation(ALICE, now).id).single()
        assertEquals(null, sent.linkPreview, "alice's row")
        assertEquals(null, row.linkPreview, "bob's row")
        assertEquals("see $URL", row.body, "body")
    }

    @Test
    fun `the sender never sends a preview for a link its own body does not hold`() {
        val conversation = conversation()

        val sent = alice.outbox.enqueue(conversation, "the link was deleted", null, LinkPreview(URL, TITLE))

        assertEquals(null, sent.linkPreview, "a preview without its link was queued")
        assertTrue(sent.attachments.isEmpty(), "attachments ${sent.attachments}")
    }

    @Test
    fun `a sentSync copy of a previewed text stores the preview on the sender's other device`() {
        val laptop = Party(ALICE, relay, clock, deviceId = 2, identity = alice.protocol.identityKeyPair)
        val ownDevices = OwnDevices(DefaultDevicesClient(alice.http)).also { it.refresh() }
        val sender =
            MessageSender(
                alice.protocol,
                alice.http,
                RecordingLogger(),
                selfSync = SelfSync(ALICE, 1, ownDevices::deviceIds, ownDevices::generation),
            )
        val text = Content.Text(now, "Agenda: $URL", linkPreview = LinkPreview(URL, TITLE))

        assertEquals(SendResult.Sent, sender.send(BOB, text, now), "send")
        laptop.pump()

        val row = laptop.messages.messages(laptop.messages.directConversation(BOB, now).id).single()
        assertEquals(StoredLinkPreview(URL, TITLE), row.linkPreview, "synced preview")
        assertEquals(MessageStatus.Sent, row.status, "a synced row is an outgoing one")
    }

    @Test
    fun `previews are not archived - a restored text has no card and the backup holds no thumbnail`() {
        val conversation = conversation()
        val thumbnail = uploadThumbnail()
        alice.outbox.enqueue(conversation, "Agenda: $URL", null, LinkPreview(URL, TITLE, image = thumbnail.pointer))
        alice.sendQueued()
        bob.pump()

        val records = BackupArchive().records(bob.messages, now, BackupTier.Free)
        val message = records.filterIsInstance<BackupRecord.Message>().single()

        assertEquals("Agenda: $URL", message.body, "archived body")
        assertTrue(message.attachments.isEmpty(), "a preview thumbnail was archived: ${message.attachments}")
        assertTrue(BackupArchive().mediaOf(bob.messages).isEmpty(), "a preview thumbnail was offered as media")
    }

    private fun ByteArray.containsSequence(needle: ByteArray): Boolean = size >= needle.size &&
        (0..size - needle.size).any { start -> needle.indices.all { this[start + it] == needle[it] } }

    /** The decrypted plaintext, per (message, index), in memory. */
    private class MemorySink : AttachmentSink {
        val stored = mutableMapOf<Pair<String, Int>, ByteArray>()

        override fun open(
            messageId: String,
            index: Int,
        ): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                stored[messageId to index] = toByteArray()
            }
        }

        override fun delete(
            messageId: String,
            index: Int,
        ) {
            stored.remove(messageId to index)
        }
    }

    private class JpegSource(
        private val bytes: ByteArray,
    ) : AttachmentSource {
        override val size: Long get() = bytes.size.toLong()
        override val contentType: String = AttachmentPointer.JPEG_CONTENT_TYPE
        override val fileName: String? = null

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ALICE = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val BOB = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val URL = "https://example.com/agenda"
        const val TITLE = "Tenants meeting agenda"
        const val DESCRIPTION = "Items for Thursday"

        /** A recognisable "image": the bytes must never appear in the uploaded blob. */
        val JPEG = ByteArray(2_048) { (it % 97).toByte() }
        val POINTER =
            AttachmentPointer(
                attachmentId = "forged-1",
                key = ByteArray(32),
                nonce = ByteArray(12),
                digest = ByteArray(32),
                size = 10,
                contentType = AttachmentPointer.JPEG_CONTENT_TYPE,
            )
    }
}
