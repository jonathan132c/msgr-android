package app.msgr.core.groups

import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.attachments.AttachmentSink
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.Random

/**
 * MSGR-6.14-ANDROID AC2: an image sent from the Android composer to a group. The composer's one funnel
 * ([AttachmentDelivery], behind AttachmentRuntime.send) routes a group conversation to the group send path — before
 * this ticket every send went to the Outbox, which sends 1:1 to the conversation's peerAci (null for a group) and
 * marked the row Failed. The photo is uploaded ONCE and ONE PUT /groups/{id}/messages carries it to every member,
 * who stores it Pending and downloads the very bytes sent (digest checked before decrypting). A 1:1 chat still goes
 * through the Outbox unchanged.
 */
class GroupAttachmentSendTest {
    @TempDir
    lateinit var dir: File

    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)
    private val plaintext = ByteArray(PLAIN_SIZE).also { Random(14).nextBytes(it) }
    private val deletedOutboxFiles = mutableListOf<String>()
    private val discardedLocal = mutableListOf<String>()

    private val outbox =
        Outbox(a.party.messages, a.party.sender, A, clock, a.party.screenshots) { deletedOutboxFiles += it }
    private val delivery =
        AttachmentDelivery(
            outbox,
            GroupAttachments(a.groups, a.party.messages, a.sender, A, clock, a.party.logger),
            { deletedOutboxFiles += it },
            { discardedLocal += it },
        )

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

    private fun createGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B, C))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        listOf(b, c).forEach { member ->
            assertEquals(listOf(ReceiveResult.GroupUpdated, ReceiveResult.GroupUpdated), member.pump(), "keys")
        }
        return (created as GroupOutcome.Created).groupId
    }

    /** The photo, encrypted and uploaded by A as AttachmentRuntime.uploadAll does, kept Ready with its outbox file. */
    private fun uploaded(): StoredAttachment {
        val source =
            object : AttachmentSource {
                override val size = PLAIN_SIZE.toLong()
                override val contentType = "image/jpeg"
                override val fileName: String? = null

                override fun open(): InputStream = ByteArrayInputStream(plaintext)
            }
        val result = AttachmentUploader(a.party.http, a.party.blobs, File(dir, "outbox")).upload(source)
        check(result is AttachmentUploadResult.Uploaded) { "upload $result" }
        return StoredAttachment(0, result.pointer, AttachmentState.Ready, result.outboxFileName)
    }

    private fun callsBy(
        caller: String,
        from: Int,
    ): List<String> = relay.calls.drop(from).filter { it.callerAci == caller }.map { "${it.method} ${it.path}" }

    @Test
    fun `one upload and one group batch carry the photo to every member, who downloads the same bytes`() {
        val groupId = createGroup()
        val conversation = checkNotNull(a.party.messages.conversation(groupId)) { "A has no group conversation" }
        assertEquals(ConversationKind.Group, conversation.kind, "A's conversation kind")
        val baseline = relay.calls.size
        val photo = uploaded()

        val delivered = delivery.deliver(conversation, MessageKind.Attachment, listOf(photo), null, PHOTO_ID)

        assertEquals(AttachmentDelivered.Sent, delivered, "the group send")
        val calls = callsBy(A, baseline)
        assertEquals(1, calls.count { it == "POST /attachments/upload-url" }, "upload-url calls: $calls")
        assertEquals(1, calls.count { it.startsWith("PUT ${FakeRelay.BLOB_BASE}") }, "object PUTs: $calls")
        assertEquals(1, calls.count { it == "PUT /groups/$groupId/messages" }, "group batches: $calls")
        assertTrue(calls.none { it.startsWith("PUT /messages/") }, "a 1:1 send went out: $calls")
        val batch = server.batches(groupId).single()
        assertEquals(setOf(B, C), batch.messages.map { it.destinationAci }.toSet(), "the batch's members")
        assertEquals(setOf("ciphertext"), batch.messages.map { it.type }.toSet(), "the batch's item types")
        assertEquals(1, batch.messages.map { it.content }.toSet().size, "the batch carries one ciphertext")
        val sent = checkNotNull(a.party.messages.message(PHOTO_ID)) { "A has no row $PHOTO_ID" }
        assertEquals(MessageStatus.Sent, sent.status, "A's row")
        assertEquals(groupId, sent.conversationId, "A's row conversation")
        assertEquals(listOf(photo.outboxFile), deletedOutboxFiles, "outbox files deleted once the send is over")
        assertTrue(discardedLocal.isEmpty(), "A's local copy was discarded: $discardedLocal")
        assertNull(a.party.messages.nextOutboxAttemptAt(), "the group photo was queued in the Outbox")

        listOf(b, c).forEach { member ->
            val results = member.pump()
            val stored = results.singleOrNull() as? ReceiveResult.Stored
            assertNotNull(stored, "${member.aci} handled the photo as $results")
            val row = checkNotNull(member.party.messages.message(checkNotNull(stored).messageId))
            assertEquals(MessageKind.Attachment, row.kind, "${member.aci}'s row kind")
            assertEquals(groupId, row.conversationId, "${member.aci}'s row conversation")
            assertEquals(photo.pointer, row.attachments.single().pointer, "${member.aci}'s pointer")
            assertEquals(AttachmentState.Pending, row.attachments.single().state, "${member.aci}'s file, undownloaded")
            val sink = MemorySink()
            val setState: (String, Int, AttachmentState) -> Unit = { id, index, state ->
                member.party.messages.setAttachmentState(id, index, state)
            }
            val temp = File(dir, "tmp-${member.aci}")
            val downloader = AttachmentDownloader(member.party.http, member.party.blobs, temp, sink, setState)

            assertEquals(mapOf(0 to AttachmentState.Ready), downloader.download(row), "${member.aci}'s download")
            assertArrayEquals(plaintext, sink.held[row.id to 0]?.toByteArray(), "${member.aci}'s decrypted photo")
        }
    }

    /** MSGR-31.19-ANDROID: a captioned photo's caption rides in the group document; a voice duration never does. */
    @Test
    fun `a caption reaches every member in the group document and a voice duration does not`() {
        val groupId = createGroup()
        val conversation = checkNotNull(a.party.messages.conversation(groupId)) { "A has no group conversation" }

        delivery.deliver(conversation, MessageKind.Attachment, listOf(uploaded()), CAPTION, PHOTO_ID)
        delivery.deliver(conversation, MessageKind.Voice, listOf(uploaded()), "4200", VOICE_ID)

        // C never pumps its mailbox here, so its sender-key state is still the one the key share built: it opens each
        // batch's ciphertext directly and reads the document a member would.
        val bodies =
            server.batches(groupId).map { batch ->
                val item = batch.messages.first { it.destinationAci == C }
                val plain =
                    GroupCipher(c.party.protocol, SignalProtocolAddress(A, 1))
                        .decrypt(Base64.getDecoder().decode(item.content))
                (ContentCodec.decode(plain) as Content.Attachment).body
            }
        assertEquals(listOf(CAPTION, null), bodies, "the group documents' bodies, photo then voice")
    }

    @Test
    fun `a 1 to 1 chat's attachment still goes through the Outbox`() {
        val conversation = a.party.messages.directConversation(B, now)
        val photo = uploaded()

        val delivered = delivery.deliver(conversation, MessageKind.Attachment, listOf(photo), null, PHOTO_ID)

        assertEquals(AttachmentDelivered.Queued, delivered, "the 1:1 send")
        assertEquals(MessageStatus.Sending, a.party.messages.message(PHOTO_ID)?.status, "A's row before its attempt")
        assertNotNull(a.party.messages.nextOutboxAttemptAt(), "the 1:1 photo was not queued in the Outbox")
        assertTrue(deletedOutboxFiles.isEmpty(), "outbox files deleted before the attempt: $deletedOutboxFiles")
        assertTrue(relay.calls.none { it.path.startsWith("/groups/") }, "a group route was called")
    }

    @Test
    fun `a group send refused before anything is stored discards the upload and the local copy`() {
        val photo = uploaded()
        val baseline = relay.calls.size
        val unknown = ConversationRow(id = "0e000000-0000-4000-8000-00000000000e", kind = ConversationKind.Group)

        val delivered = delivery.deliver(unknown, MessageKind.Attachment, listOf(photo), null, PHOTO_ID)

        assertEquals(AttachmentDelivered.Refused, delivered, "the send to a group not held")
        assertNull(a.party.messages.message(PHOTO_ID), "a row was stored")
        assertEquals(listOf(photo.outboxFile), deletedOutboxFiles, "the uploaded outbox file")
        assertEquals(listOf(PHOTO_ID), discardedLocal, "the local copy")
        assertEquals(emptyList<String>(), callsBy(A, baseline), "requests after the refusal")
    }

    @Test
    fun `a group batch the relay refuses leaves the row Failed and deletes the outbox file`() {
        val groupId = createGroup()
        val conversation = checkNotNull(a.party.messages.conversation(groupId))
        val routes = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.PUT && request.path == "/groups/$groupId/messages") {
                HttpResponse(500, """{"error":{"code":"INTERNAL"}}""")
            } else {
                routes?.invoke(caller, device, request)
            }
        }
        val photo = uploaded()

        val delivered = delivery.deliver(conversation, MessageKind.Attachment, listOf(photo), null, PHOTO_ID)

        assertEquals(AttachmentDelivered.Failed, delivered, "the refused group send")
        assertEquals(MessageStatus.Failed, a.party.messages.message(PHOTO_ID)?.status, "A's row")
        assertEquals(listOf(photo.outboxFile), deletedOutboxFiles, "outbox files deleted once the send is over")
        assertTrue(discardedLocal.isEmpty(), "the local copy of a stored row was discarded: $discardedLocal")
        assertTrue(b.pump().isEmpty(), "B received a refused batch")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val PLAIN_SIZE = 70_000
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val NAME = "Tenants Union"
        const val CAPTION = "Lunch at Rosa’s 4417"
        const val VOICE_ID = "6f000000-0000-4000-8000-000000000002"
        const val PHOTO_ID = "6f000000-0000-4000-8000-000000000001"
    }
}
