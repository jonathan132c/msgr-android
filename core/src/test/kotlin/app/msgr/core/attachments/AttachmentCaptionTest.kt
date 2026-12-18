package app.msgr.core.attachments

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.StoredAttachment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
 * MSGR-31.19-ANDROID: a captioned photo or clip sent to a 1:1 chat carries its caption in the encrypted document
 * (docs/content-schema.md already allows an optional attachment `body`), and a voice note's row body — its duration in
 * ms — never travels as one. Before this ticket [Outbox] built every attachment document without a body.
 */
class AttachmentCaptionTest {
    @TempDir
    lateinit var outboxDir: File

    private val now = 1_700_000_000_000L
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)
    private val outbox = Outbox(alice.messages, alice.sender, ALICE, clock, alice.screenshots)

    private fun uploaded(): StoredAttachment {
        val bytes = ByteArray(SIZE) { it.toByte() }
        val source =
            object : AttachmentSource {
                override val size = SIZE.toLong()
                override val contentType = "image/jpeg"
                override val fileName: String? = null

                override fun open(): InputStream = ByteArrayInputStream(bytes)
            }
        val result = AttachmentUploader(alice.http, alice.blobs, outboxDir).upload(source)
        check(result is AttachmentUploadResult.Uploaded) { "upload $result" }
        return StoredAttachment(0, result.pointer, AttachmentState.Ready, result.outboxFileName)
    }

    /** Sends [kind] with [body] to Bob and returns the document Bob decrypts. */
    private fun sentDocument(
        kind: MessageKind,
        body: String?,
    ): Content.Attachment {
        val conversation = alice.messages.directConversation(BOB, now)
        outbox.enqueueAttachment(conversation.id, kind, listOf(uploaded()), body)
        outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val envelope = relay.pending(BOB, 1).single()
        val decrypted =
            SessionCipher(bob.protocol, SignalProtocolAddress(ALICE, 1))
                .decrypt(PreKeySignalMessage(Base64.getDecoder().decode(envelope.content)))
        val content = ContentCodec.decode(decrypted)
        check(content is Content.Attachment) { "bob decrypted $content" }
        return content
    }

    @Test
    fun `a caption typed on a photo reaches the peer in the attachment document`() {
        val content = sentDocument(MessageKind.Attachment, CAPTION)

        assertEquals(CAPTION, content.body, "the caption bob decrypted")
        assertEquals(1, content.attachments.size, "pointers")
    }

    @Test
    fun `a photo with no caption sends no body, byte for byte as before`() {
        assertNull(sentDocument(MessageKind.Attachment, null).body, "body without a caption")
    }

    @Test
    fun `a camera view once photo's caption reaches the peer and a picker view once photo still sends none`() {
        // MSGR-31.20-ANDROID: the camera's review sends the typed caption on its view-once photo; the picker's
        // view-once rows have a null body, so their documents are byte for byte what they were.
        assertEquals(CAPTION, sentDocument(MessageKind.ViewOnce, CAPTION).body, "the caption bob decrypted")
        assertNull(Outbox.attachmentCaption(MessageKind.ViewOnce, null), "a picker view-once photo's body")
        assertNull(Outbox.attachmentCaption(MessageKind.ViewOnce, "  "), "a blank caption")
    }

    @Test
    fun `a voice note's duration is never sent as a caption`() {
        assertNull(sentDocument(MessageKind.Voice, "4200").body, "the voice row's body travelled as a caption")
    }

    private companion object {
        const val ALICE = "0a000000-0000-4000-8000-00000000000a"
        const val BOB = "0b000000-0000-4000-8000-00000000000b"
        const val SIZE = 2_048
        const val CAPTION = "Lunch at Rosa’s 4417"
    }
}
