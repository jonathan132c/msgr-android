package app.msgr.core.content

import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoAttachmentExpiryTest {
    private val sentAt = 1_700_000_000_000L
    private val video = AttachmentPointer(
        attachmentId = "e539a4ce-c6b8-4f0b-9999-1db17f92f237",
        key = ByteArray(32),
        nonce = ByteArray(12),
        digest = ByteArray(32),
        size = 3000,
        contentType = "video/mp4",
        expireAfterSendSeconds = AttachmentPointer.VIDEO_MAX_SECONDS,
    )

    @Test
    fun `the iOS wire field round trips and a video expires unread`() {
        val sent = Content.Attachment(sentAt, listOf(video), expireTimerSeconds = 30)
        val received = ContentCodec.decode(ContentCodec.encode(sent)) as Content.Attachment
        assertEquals(video, received.attachments.single())
        val row = MessageRow(
            id = "video",
            conversationId = "chat",
            senderAci = "sender",
            sentAt = sentAt,
            receivedAt = sentAt + 2_000,
            status = MessageStatus.Delivered,
            attachments = listOf(StoredAttachment(0, received.attachments.single(), AttachmentState.Pending)),
        )
        val stored = ExpiryRules.incoming(row, received.expireTimerSeconds)
        val expiry = sentAt + 30_000
        assertEquals(expiry, stored.expireAt)
        assertEquals(expiry, ExpiryRules.onRead(stored, sentAt + 20_000).expireAt)
        assertTrue(stored.backupExcluded)
        assertTrue(ExpiryRules.videoExpired(received, expiry))
        val day = ExpiryRules.outgoing(row, 0)
        assertEquals(sentAt + 86_400_000, day.expireAt)
        assertTrue(day.backupExcluded)
    }

    @Test
    fun `an out of range timer or a timer on a nonvideo document is unsupported`() {
        val invalid = listOf(
            video.copy(expireAfterSendSeconds = 86_401),
            video.copy(expireAfterSendSeconds = 0),
            video.copy(contentType = "image/jpeg"),
            video.copy(viewOnce = true),
        )
        for (pointer in invalid) {
            val bytes = ContentCodec.encode(Content.Attachment(sentAt, listOf(pointer)))
            assertTrue(ContentCodec.decode(bytes) is Content.Unsupported)
        }
    }
}
