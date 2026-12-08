package app.msgr.core.messaging

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.14-ANDROID (MSGR-6.12-IOS's contract): an attachment document WITH `groupId` arriving 1:1 is Unsupported —
 * shown as an "Unsupported message" row, never filed as a photo in the 1:1 conversation and never downloaded. A 1:1
 * attachment without one is stored as before.
 */
class GroupAttachmentOneToOneTest {
    private val now = T0
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, { now })
    private val bob = Party(BOB, relay, { now })
    private val pointer =
        AttachmentPointer(
            attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
            key = ByteArray(32) { 0x11 },
            nonce = ByteArray(12) { 0x22 },
            digest = ByteArray(32) { 0x33 },
            size = 48_213,
            contentType = "image/jpeg",
        )

    @Test
    fun `an attachment naming a group that arrives 1 to 1 is an Unsupported row, never a photo`() {
        alice.sender.send(BOB, Content.Attachment(now, listOf(pointer), groupId = GROUP), now)

        val results = bob.pump()

        assertTrue(results.singleOrNull() is ReceiveResult.Unsupported, "Bob handled it as $results")
        val conversation = checkNotNull(bob.messages.findDirectConversation(ALICE)) { "no conversation with Alice" }
        val rows = bob.messages.messages(conversation.id)
        assertEquals(listOf(MessageKind.Unsupported), rows.map { it.kind }, "Bob's rows")
        assertTrue(rows.single().attachments.isEmpty(), "the Unsupported row carries files: ${rows.single()}")
        assertTrue(bob.messages.pendingDownloads().isEmpty(), "Bob queued a download")
    }

    @Test
    fun `a 1 to 1 attachment without a groupId is still stored as a pending photo`() {
        alice.sender.send(BOB, Content.Attachment(now, listOf(pointer)), now)

        val results = bob.pump()

        assertTrue(results.singleOrNull() is ReceiveResult.Stored, "Bob handled it as $results")
        val conversation = checkNotNull(bob.messages.findDirectConversation(ALICE))
        val row = bob.messages.messages(conversation.id).single()
        assertEquals(MessageKind.Attachment, row.kind, "Bob's row kind")
        assertEquals(AttachmentState.Pending, row.attachments.single().state, "Bob's file")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ALICE = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b1"
        const val GROUP = "0f7a2b8e-6c1d-4f3a-9b2e-5d4c3b2a1f00"
    }
}
