package app.msgr.core.groups

import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.ReceiveResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import java.io.File
import java.util.Base64

/**
 * MSGR-6.14-ANDROID AC1 (Jira MSGR-642): a group photo sent from iOS — the shared `attachment-group` vector of
 * docs/content-schema.md, its groupId swapped for the test group's — arrives in a group envelope from an active member
 * and is stored in the group's conversation as a kind-Attachment row with its file Pending (downloaded after the ack
 * exactly like a 1:1 attachment), never as an Unsupported row. A document naming another group, or none, is ignored
 * with no row (the iOS contract's groupId gate).
 */
class GroupAttachmentReceiveTest {
    private val now = T0
    private val clock = { now }

    /** The relay with FakeGroupServer's group routes installed. */
    private val relay = FakeRelay().also { FakeGroupServer(it) }
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)

    private fun createGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        assertEquals(listOf(ReceiveResult.GroupUpdated, ReceiveResult.GroupUpdated), b.pump(), "B's keys")
        return (created as GroupOutcome.Created).groupId
    }

    /** [json], padded and sender-key encrypted by A exactly as GroupSender does, delivered to B tagged [groupId]. */
    private fun deliverFromA(
        groupId: String,
        json: String,
        guid: String = "group-attachment-guid",
    ) {
        val distributionId = checkNotNull(a.groups.group(groupId)).distributionId
        val plaintext = ContentCodec.pad(json.toByteArray(Charsets.UTF_8))
        val ciphertext = GroupCipher(a.party.protocol, SignalProtocolAddress(A, 1)).encrypt(distributionId, plaintext)
        val content = Base64.getEncoder().encodeToString(ciphertext.serialize())
        relay.deliver(B, 1, IncomingEnvelope(guid, "ciphertext", A, 1, now, content, groupId))
    }

    @Test
    fun `an active member's group photo is stored as a pending attachment row, not Unsupported`() {
        val groupId = createGroup()
        val document = vector("attachment-group").replace(VECTOR_GROUP, groupId)

        deliverFromA(groupId, document)

        val results = b.pump()
        val stored = results.singleOrNull() as? ReceiveResult.Stored
        assertTrue(stored != null, "B handled the group photo as $results")
        val row = b.party.messages.messages(groupId).single()
        assertEquals(checkNotNull(stored).messageId, row.id, "the stored row")
        assertEquals(MessageKind.Attachment, row.kind, "the row's kind")
        assertEquals(A, row.senderAci, "the row's sender")
        assertEquals(VECTOR_TIMESTAMP, row.sentAt, "the row's sent time (the document's timestamp)")
        val attachment = row.attachments.single()
        assertEquals(AttachmentState.Pending, attachment.state, "the file is downloaded after the ack")
        assertEquals(VECTOR_ATTACHMENT, attachment.pointer.attachmentId, "the pointer B holds")
        assertEquals("image/jpeg", attachment.pointer.contentType, "the pointer's type")
        assertTrue(attachment.pointer.isImage, "B's pointer is an image: ${attachment.pointer}")
        assertEquals(listOf(row.id), b.party.messages.pendingDownloads().map { it.id }, "B's pending downloads")
    }

    @Test
    fun `a group attachment naming another group is ignored with no row`() {
        val groupId = createGroup()

        deliverFromA(groupId, vector("attachment-group"))

        assertEquals(listOf(ReceiveResult.Ignored), b.pump(), "B's handling of a photo naming another group")
        assertTrue(b.party.messages.messages(groupId).isEmpty(), "B stored ${b.party.messages.messages(groupId)}")
    }

    @Test
    fun `a 1 to 1 attachment document inside a group envelope is ignored with no row`() {
        val groupId = createGroup()

        deliverFromA(groupId, vector("attachment-photo"))

        assertEquals(listOf(ReceiveResult.Ignored), b.pump(), "B's handling of an attachment naming no group")
        assertTrue(b.party.messages.messages(groupId).isEmpty(), "B stored ${b.party.messages.messages(groupId)}")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val NAME = "Tenants Union"
        const val VECTOR_GROUP = "0f7a2b8e-6c1d-4f3a-9b2e-5d4c3b2a1f00"
        const val VECTOR_ATTACHMENT = "0f8e2a64-5b3c-4d1e-9a7f-2c6b8d4e1a35"
        const val VECTOR_TIMESTAMP = 1_800_000_720_000L

        /** The fenced JSON line of [name] in docs/content-schema.md. */
        fun vector(name: String): String {
            val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
            val fence = Regex("```json vector=$name [^\\n]*\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
            return checkNotNull(fence.find(File(path).readText(Charsets.UTF_8))) { "no vector $name" }.groupValues[1]
        }
    }
}
