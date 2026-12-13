package app.msgr.core.messaging

import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSink
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.camera.SendTarget
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.groups.AttachmentDelivered
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupAttachments
import app.msgr.core.groups.GroupParty
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/**
 * MSGR-31.20-ANDROID: View once on the camera's review and send, over [FakeRelay] with real libsignal parties. One
 * capture sent view-once to two chats makes ONE upload and two separately encrypted view-once messages with the same
 * pointer (`viewOnce` set) and the caption, keeps no local copy and never reaches My story; the receiving side opens
 * the photo once and then reads it as consumed; a download that did not go and a decrypt that did not go are distinct
 * and never openable; a view-once clip is refused before any request; and nothing about the send reaches the log.
 */
// UnusedPrivateProperty: the group server and the peer D only have to be registered with the relay.
@Suppress("UnusedPrivateProperty")
class CaptureSendViewOnceTest {
    @TempDir
    lateinit var dir: File

    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)
    private val d = GroupParty(D, relay, clock)
    private val logger = a.party.logger
    private val kept = mutableListOf<String>()
    private val deleted = mutableListOf<String>()
    private var nextId = 0
    private val bytes = ByteArray(MEDIA_SIZE) { (0xFF - it % 7).toByte() }.also { it[0] = 0xFF.toByte() }

    private fun source(type: String) = object : AttachmentSource {
        override val size = MEDIA_SIZE.toLong()
        override val contentType = type
        override val fileName: String? = null

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    private val media = source("image/jpeg")

    private fun captureSend() = CaptureSend(
        uploader = AttachmentUploader(a.party.http, a.party.blobs, File(dir, "outbox"), logger),
        delivery =
        AttachmentDelivery(
            a.party.outbox,
            GroupAttachments(a.groups, a.party.messages, a.sender, A, clock, logger),
            { deleted += it },
            {},
        ),
        directConversation = { aci, at -> a.party.messages.directConversation(aci, at) },
        keepCopy = { id, _, _ -> kept += id },
        deleteOutboxFile = { deleted += it },
        discardLocal = {},
        story = StoryPost { error("a view-once send must never post My story") },
        protocolWork = { it() },
        clock = clock,
        newId = { "6f000000-0000-4000-8000-%012d".format(++nextId) },
        logger = logger,
    )

    private fun chat(peer: GroupParty): ConversationRow = a.party.messages.directConversation(peer.aci, T0 - 5_000)

    private fun once(vararg chats: ConversationRow) = CaptureSendPlan(
        story = false,
        chats = chats.toList(),
        contacts = emptyList(),
        viewOnce = true,
    )

    private fun send(
        plan: CaptureSendPlan,
        from: AttachmentSource = media,
    ): CaptureSendReport = runBlocking { captureSend().send(from, AttachmentOptions(), CAPTION, plan) }

    private fun runOutbox() {
        now += Outbox.ATTEMPT_AT_MS.first()
        a.party.outbox.runDue(now)
    }

    private fun calls(): List<String> = relay.calls.filter { it.callerAci == A }.map { "${it.method} ${it.path}" }

    /** What [member] decrypts from its single waiting envelope of A's: the document and the ciphertext it came in. */
    private fun decrypted(member: GroupParty): Pair<Content.Attachment, String> {
        val envelope = relay.pending(member.aci, 1).single()
        val padded =
            SessionCipher(member.party.protocol, SignalProtocolAddress(A, 1))
                .decrypt(PreKeySignalMessage(Base64.getDecoder().decode(envelope.content)))
        return (ContentCodec.decode(padded) as Content.Attachment) to envelope.content
    }

    /** The encrypted attachment store, in memory: what is held and what was deleted. */
    private class MemorySink : AttachmentSink {
        val held = HashMap<Pair<String, Int>, ByteArrayOutputStream>()

        override fun open(
            messageId: String,
            index: Int,
        ): OutputStream = ByteArrayOutputStream().also { held[messageId to index] = it }

        override fun delete(
            messageId: String,
            index: Int,
        ) {
            held.remove(messageId to index)
        }
    }

    private val sink = MemorySink()

    private fun downloader(blobs: BlobTransport = b.party.blobs) = AttachmentDownloader(
        b.party.http,
        blobs,
        File(dir, "tmp"),
        sink,
        { id, index, state -> b.party.messages.setAttachmentState(id, index, state) },
    )

    /** B's one stored row of A's view-once photo (read fresh from the store). */
    private fun received(): MessageRow {
        val conversation = b.party.messages.allConversations().single()
        return b.party.messages.messages(conversation.id).single()
    }

    private fun consume(row: MessageRow): Boolean = ViewOnce.consume(b.party.messages, { sink.delete(it, 0) }, row.id)

    private fun sendOnceToB(): MessageRow {
        send(once(chat(b)))
        runOutbox()
        val results = b.pump()
        assertTrue(results.single() is ReceiveResult.Stored, "B's receive: $results")
        return received()
    }

    @Test
    fun `view once to two chats makes one upload and two separately encrypted messages with the same pointer`() {
        val plan = once(chat(b), chat(c))

        val report = send(plan)
        runOutbox()

        assertEquals(CaptureUpload.Done, report.upload, "the upload")
        assertEquals(List(2) { AttachmentDelivered.Queued }, report.delivered, "the deliveries")
        assertFalse(report.story, "the report's story")
        val sent = calls()
        assertEquals(1, sent.count { it == "POST /attachments/upload-url" }, "upload-url calls: $sent")
        assertEquals(1, sent.count { it.startsWith("PUT ${FakeRelay.BLOB_BASE}") }, "object PUTs: $sent")
        val peers = sent.filter { it.startsWith("PUT /messages/") }.map { it.substringAfterLast('/') }
        assertEquals(setOf(B, C), peers.toSet(), "one message per chat: $sent")
        val documents = listOf(b, c).map { decrypted(it) }
        assertEquals(2, documents.map { it.second }.toSet().size, "the two ciphertexts are separate")
        val pointers = documents.map { it.first.attachments.single() }
        assertEquals(1, pointers.toSet().size, "the pointers are one: $pointers")
        assertTrue(pointers.first().viewOnce, "pointer.viewOnce")
        assertEquals("image/jpeg", pointers.first().contentType, "the content type")
        assertEquals(List(2) { CAPTION }, documents.map { it.first.body }, "the captions")
        assertEquals(setOf(pointers.first().attachmentId), relay.storedBlobs.keys, "the stored object")
        val rows = plan.chats.map { a.party.messages.messages(it.id).single() }
        assertEquals(List(2) { MessageKind.ViewOnce }, rows.map { it.kind }, "the sender's rows' kind")
        val states = rows.map { it.attachments.single().state }
        assertEquals(List(2) { AttachmentState.Viewed }, states, "the sender's rows' state: nothing to open")
        assertTrue(kept.isEmpty(), "a local copy was kept: $kept")
        assertEquals(1, deleted.size, "the shared outbox file is deleted once: $deleted")
    }

    @Test
    fun `a view once photo opens once on the receiving side and then reads opened`() {
        val sent = sendOnceToB()
        assertEquals(MessageKind.ViewOnce, sent.kind, "B's row kind")
        assertEquals(AttachmentState.Pending, sent.attachments.single().state, "B's row before the download")
        assertTrue(sent.attachments.single().pointer.viewOnce, "B's pointer.viewOnce")
        assertFalse(ViewOnce.openable(sent, B), "a Pending photo is not openable")

        assertEquals(mapOf(0 to AttachmentState.Ready), downloader().download(sent), "the download")
        val first = received()
        assertTrue(ViewOnce.openable(first, B), "the first open")
        assertArrayEquals(bytes, sink.held[first.id to 0]?.toByteArray(), "the bytes the first open reads")
        assertFalse(ViewOnce.openable(first, A), "the sender's own side is never openable")

        assertTrue(ViewOnce.consume(b.party.messages, { sink.delete(it, 0) }, first.id), "the close consumes it")
        assertTrue(sink.held.isEmpty(), "plaintext still held: ${sink.held.keys}")
        val second = received()
        assertEquals(AttachmentState.Viewed, second.attachments.single().state, "the state after the close")
        val downloads = relay.calls.size
        assertFalse(ViewOnce.openable(second, B), "the second open")
        assertFalse(ViewOnce.consume(b.party.messages, { sink.delete(it, 0) }, first.id), "a second close is a no-op")
        assertEquals(emptyMap<Int, AttachmentState>(), downloader().download(second), "nothing is fetched again")
        assertEquals(downloads, relay.calls.size, "requests after the first open: ${relay.calls.drop(downloads)}")
        assertEquals(AttachmentState.Viewed, received().attachments.single().state, "it stays Viewed")
        assertTrue(sink.held.isEmpty(), "the second open left plaintext behind")
    }

    @Test
    fun `a download that did not go is Pending and a decrypt that did not go is Failed, neither openable`() {
        val pending = sendOnceToB()
        val unreachable = object : BlobTransport by b.party.blobs {
            override fun get(
                url: String,
                sink: OutputStream,
            ): Int = 503
        }
        assertEquals(mapOf(0 to AttachmentState.Pending), downloader(unreachable).download(pending), "download failure")
        val retryable = received()
        assertEquals(AttachmentState.Pending, retryable.attachments.single().state, "download failure state")
        assertFalse(ViewOnce.openable(retryable, B), "a Pending photo is openable")
        assertFalse(consume(retryable), "a Pending photo is consumed")
        assertEquals(AttachmentState.Pending, received().attachments.single().state, "the state after a consume")

        // The same photo, its stored object altered after the PUT: the digest check refuses it (never decrypted).
        val blobId = retryable.attachments.single().pointer.attachmentId
        val stored = checkNotNull(relay.storedBlobs[blobId])
        stored[stored.size / 2] = (stored[stored.size / 2].toInt() xor 1).toByte()
        assertEquals(mapOf(0 to AttachmentState.Failed), downloader().download(retryable), "decrypt failure")
        val failed = received()
        assertEquals(AttachmentState.Failed, failed.attachments.single().state, "decrypt failure state")
        assertFalse(ViewOnce.openable(failed, B), "a Failed photo is openable")
        assertFalse(consume(failed), "a Failed photo is consumed")
        assertTrue(sink.held.isEmpty(), "plaintext held for a failed photo: ${sink.held.keys}")
    }

    @Test
    fun `my story is never posted for a view once send, whether by the plan or the rules`() {
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            CaptureSendPlan(story = true, chats = emptyList(), contacts = emptyList(), viewOnce = true)
        }
        assertTrue("My story" in thrown.message.orEmpty(), "the refusal names the rule: ${thrown.message}")

        val mara = SendTarget.Chat(chat(b))
        val plan = SendSheetRules.plan(setOf(SendTarget.MyStory.key, mara.key), listOf(SendTarget.MyStory, mara), true)
        assertFalse(plan.story, "the plan's story")
        assertTrue(plan.viewOnce, "the plan's viewOnce")
        assertEquals(1, plan.count, "the picked story is retained but not live")

        // The report of a send whose plan says view once never has a story, and the story seam above would throw.
        assertFalse(send(plan).story, "the report's story")
    }

    @Test
    fun `a view once clip is refused before any request and a refused one logs only its event name`() {
        val baseline = relay.calls.size

        val report = send(once(chat(b)), from = source("video/mp4"))

        assertEquals(CaptureUpload.Failed, report.upload, "the upload")
        assertFalse(report.enqueued, "the review must stay open")
        assertEquals(baseline, relay.calls.size, "requests made: ${relay.calls.drop(baseline)}")
        assertTrue(a.party.messages.messages(chat(b).id).isEmpty(), "a row was stored")
        assertTrue("msgr.camera capture_send_view_once_refused" in logger.lines, "log lines: ${logger.lines}")
    }

    @Test
    fun `a view once send to two chats logs no caption, recipient or content`() {
        val chats = listOf(chat(b), chat(c), chat(d))
        val secrets =
            mapOf(
                "the caption" to CAPTION,
                "the first image bytes as hex" to bytes.take(16).joinToString("") { "%02x".format(it) },
                "the first image bytes as base64" to Base64.getEncoder().encodeToString(bytes.copyOf(16)),
            ) + listOf(A, B, C, D).associateBy { "the aci $it" } +
                chats.associate { "the conversation ${it.id}" to it.id }

        // Success, then the receivers; the relay refusing one peer five times; a refused object PUT; a refused clip.
        send(once(chats[0], chats[1]))
        runOutbox()
        b.pump()
        c.pump()
        val routes = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.PUT && request.path == "/messages/$D") {
                HttpResponse(500, """{"error":{"code":"INTERNAL"}}""")
            } else {
                routes?.invoke(caller, device, request)
            }
        }
        send(once(chats[2]))
        repeat(Outbox.ATTEMPT_AT_MS.size) {
            now += 20_000
            a.party.outbox.runDue(now)
        }
        relay.blobPutStatus = 500
        send(once(chats[0]))
        send(once(chats[0]), from = source("video/mp4"))

        val lines = (logger.lines + b.party.logger.lines + c.party.logger.lines)
        assertTrue(lines.isNotEmpty(), "the sink recorded nothing, so it proves nothing")
        val named = lines.filter { "capture_send_upload_failed" in it || "capture_send_view_once_refused" in it }
        assertEquals(2, named.size, "the refusals are named: $lines")
        val text = lines.joinToString("\n").lowercase()
        secrets.forEach { (what, secret) -> assertTrue(secret.lowercase() !in text, "a log line carries $what: $text") }
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val MEDIA_SIZE = 70_000
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val D = "0d000000-0000-4000-8000-00000000000d"
        const val CAPTION = "Lunch at Rosa’s 4417"
    }
}
