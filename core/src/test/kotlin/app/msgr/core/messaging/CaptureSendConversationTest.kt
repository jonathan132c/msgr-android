package app.msgr.core.messaging

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.groups.AttachmentDelivered
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupAttachments
import app.msgr.core.groups.GroupParty
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Base64

/**
 * MSGR-31.21-ANDROID: a capture taken from inside one conversation sends through [SendSheetRules.conversationPlan] and
 * [CaptureSend] to that conversation ONLY, over [FakeRelay] with real libsignal parties: one upload, exactly one
 * message PUT to the named peer, none to anyone else, the caption on it, and My story never posted (its seam fails the
 * test if it is called). With View once the one message is a view-once photo.
 */
// UnusedPrivateProperty: the group server and the peer D only have to be registered with the relay.
@Suppress("UnusedPrivateProperty")
class CaptureSendConversationTest {
    @TempDir
    lateinit var dir: File

    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)
    private val logger = a.party.logger
    private var nextId = 0
    private val bytes = ByteArray(MEDIA_SIZE) { (0xFF - it % 7).toByte() }.also { it[0] = 0xFF.toByte() }
    private val media =
        object : AttachmentSource {
            override val size = MEDIA_SIZE.toLong()
            override val contentType = "image/jpeg"
            override val fileName: String? = null

            override fun open(): InputStream = ByteArrayInputStream(bytes)
        }

    private fun captureSend() = CaptureSend(
        uploader = AttachmentUploader(a.party.http, a.party.blobs, File(dir, "outbox"), logger),
        delivery =
        AttachmentDelivery(
            a.party.outbox,
            GroupAttachments(a.groups, a.party.messages, a.sender, A, clock, logger),
            {},
            {},
        ),
        directConversation = { aci, at -> a.party.messages.directConversation(aci, at) },
        keepCopy = { _, _, _ -> },
        deleteOutboxFile = {},
        discardLocal = {},
        story = StoryPost { error("a conversation send must never post My story") },
        protocolWork = { it() },
        clock = clock,
        newId = { "6f000000-0000-4000-8000-%012d".format(++nextId) },
        logger = logger,
    )

    private fun chat(peer: GroupParty): ConversationRow = a.party.messages.directConversation(peer.aci, T0 - 5_000)

    private fun send(
        row: ConversationRow,
        viewOnce: Boolean = false,
    ): CaptureSendReport = runBlocking {
        captureSend().send(media, AttachmentOptions(), CAPTION, SendSheetRules.conversationPlan(row, viewOnce))
    }

    private fun runOutbox() {
        now += Outbox.ATTEMPT_AT_MS.first()
        a.party.outbox.runDue(now)
    }

    private fun calls(): List<String> = relay.calls.filter { it.callerAci == A }.map { "${it.method} ${it.path}" }

    private fun decrypted(member: GroupParty): Content.Attachment {
        val envelope = relay.pending(member.aci, 1).single()
        val padded =
            SessionCipher(member.party.protocol, SignalProtocolAddress(A, 1))
                .decrypt(PreKeySignalMessage(Base64.getDecoder().decode(envelope.content)))
        return ContentCodec.decode(padded) as Content.Attachment
    }

    @Test
    fun `a conversation send makes one upload and one message to that peer and none to anyone else`() {
        val bChat = chat(b)
        // C has a chat too: it is in the store, and still gets nothing.
        val cChat = chat(c)

        val report = send(bChat)
        runOutbox()

        assertEquals(CaptureUpload.Done, report.upload, "the upload")
        assertEquals(listOf(AttachmentDelivered.Queued), report.delivered, "the deliveries")
        assertFalse(report.story, "the report's story")
        val sent = calls()
        assertEquals(1, sent.count { it == "POST /attachments/upload-url" }, "upload-url calls: $sent")
        assertEquals(1, sent.count { it.startsWith("PUT ${FakeRelay.BLOB_BASE}") }, "object PUTs: $sent")
        val messages = sent.filter { it.startsWith("PUT /messages/") }
        assertEquals(listOf("PUT /messages/$B"), messages, "exactly one message, to B: $sent")
        assertEquals(1, relay.pending(B, 1).size, "B's waiting envelopes")
        assertEquals(0, relay.pending(C, 1).size, "C's waiting envelopes")
        val document = decrypted(b)
        assertEquals(CAPTION, document.body, "the caption travelled")
        assertEquals(1, a.party.messages.messages(bChat.id).size, "A's rows in the named chat")
        assertEquals(0, a.party.messages.messages(cChat.id).size, "A's rows in the other chat")
    }

    @Test
    fun `a conversation send with view once is one view once photo to that peer`() {
        val bChat = chat(b)

        send(bChat, viewOnce = true)
        runOutbox()

        val document = decrypted(b)
        assertTrue(document.attachments.single().viewOnce, "pointer.viewOnce")
        val row = a.party.messages.messages(bChat.id).single()
        assertEquals(MessageKind.ViewOnce, row.kind, "the sender's row")
        assertEquals(listOf("PUT /messages/$B"), calls().filter { it.startsWith("PUT /messages/") }, "the one PUT")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val MEDIA_SIZE = 70_000
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val CAPTION = "Lunch at Rosa’s 4417"
    }
}
