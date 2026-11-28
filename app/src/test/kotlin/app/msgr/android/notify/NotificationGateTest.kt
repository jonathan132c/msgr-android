package app.msgr.android.notify

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.DecryptFailure
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoredAttachment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-3.7-ANDROID: only a freshly stored incoming text, received while the app is backgrounded, notifies. */
class NotificationGateTest {
    private fun row(
        sender: String = PEER,
        kind: MessageKind = MessageKind.Text,
        body: String? = "hi",
    ) = MessageRow(id = "m1", conversationId = "c1", senderAci = sender, sentAt = 1, body = body, kind = kind)

    @Test
    fun `a stored envelope in the background is a candidate`() {
        val id = NotificationGate.candidate(STORED, foreground = false)

        assertEquals("m1", id, "candidate")
    }

    @Test
    fun `nothing is a candidate while the app is in the foreground`() {
        val id = NotificationGate.candidate(STORED, foreground = true)

        assertNull(id, "candidate in the foreground")
    }

    @Test
    fun `a replay, a receipt or a decrypt failure is never a candidate`() {
        listOf(
            EnvelopeOutcome.Ack(null),
            EnvelopeOutcome.Ack(ReceiveResult.StatusAdvanced(1)),
            EnvelopeOutcome.Ack(ReceiveResult.DecryptFailed(DecryptFailure.Invalid)),
            EnvelopeOutcome.Ack(ReceiveResult.Duplicate),
        ).forEach { outcome ->
            assertNull(NotificationGate.candidate(outcome, foreground = false), "candidate for $outcome")
        }
    }

    /**
     * MSGR-3.21-ANDROID: a typing start or stop (1:1 or in-group) answers TypingUpdated, an unknown group's typing
     * Ignored, a malformed in-group document Unsupported — none is a received message, so none may become a candidate.
     */
    @Test
    fun `a typing start or stop, an ignored envelope or an unsupported document is never a candidate`() {
        listOf(
            EnvelopeOutcome.Ack(ReceiveResult.TypingUpdated),
            EnvelopeOutcome.Ack(ReceiveResult.Ignored),
            EnvelopeOutcome.Ack(ReceiveResult.Unsupported("m1")),
        ).forEach { outcome ->
            assertNull(NotificationGate.candidate(outcome, foreground = false), "candidate for $outcome")
        }
    }

    @Test
    fun `only an incoming text with a body notifies, never this account's own sentSync`() {
        assertTrue(NotificationGate.notifies(row(), SELF), "incoming text")
        assertFalse(NotificationGate.notifies(row(sender = SELF), SELF), "own sentSync row")
        assertFalse(NotificationGate.notifies(row(kind = MessageKind.TimerUpdate), SELF), "timer row")
        val unsupported = row(kind = MessageKind.Unsupported, body = null)
        assertFalse(NotificationGate.notifies(unsupported, SELF), "unsupported row")
    }

    /** MSGR-19.4-ANDROID: only a ReactionStored is a reaction candidate, and only in the background. */
    @Test
    fun `a stored reaction in the background is a reaction candidate and never a message candidate`() {
        assertEquals(REACTED.result, NotificationGate.reactionCandidate(REACTED, foreground = false), "background")
        assertNull(NotificationGate.reactionCandidate(REACTED, foreground = true), "foreground")
        assertNull(NotificationGate.candidate(REACTED, foreground = false), "the message rule for a reaction")
    }

    @Test
    fun `an edit, pin, remove or replayed reaction (MessageChanged) and a stored text are never reaction candidates`() {
        listOf(
            EnvelopeOutcome.Ack(ReceiveResult.MessageChanged("m1")),
            EnvelopeOutcome.Ack(ReceiveResult.Dropped),
            EnvelopeOutcome.Ack(null),
            STORED,
        ).forEach { outcome ->
            assertNull(NotificationGate.reactionCandidate(outcome, foreground = false), "reaction candidate $outcome")
        }
    }

    @Test
    fun `a reaction notifies only the author of the message and never for the user's own reaction`() {
        assertTrue(NotificationGate.reactionNotifies(row(sender = SELF), PEER, SELF), "peer reacts to mine")
        assertFalse(NotificationGate.reactionNotifies(row(sender = PEER), PEER, SELF), "peer reacts to theirs")
        assertFalse(NotificationGate.reactionNotifies(row(sender = SELF), SELF, SELF), "my own reaction")
    }

    @Test
    fun `a text is a comment, an image or GIF attachment a photo, anything else a file`() {
        val text = row(sender = SELF)
        val photo = attachmentRow(MessageKind.Attachment, "image/jpeg")
        val gif = attachmentRow(MessageKind.Attachment, "image/gif")
        val pdf = attachmentRow(MessageKind.Attachment, "application/pdf")
        val voice = attachmentRow(MessageKind.Voice, "audio/mp4")
        val viewOnce = attachmentRow(MessageKind.ViewOnce, "image/jpeg")

        assertEquals(ReactionTarget.Comment, NotificationGate.reactionTarget(text), "text")
        assertEquals(ReactionTarget.Photo, NotificationGate.reactionTarget(photo), "photo")
        assertEquals(ReactionTarget.Photo, NotificationGate.reactionTarget(gif), "gif")
        assertEquals(ReactionTarget.File, NotificationGate.reactionTarget(pdf), "file")
        assertEquals(ReactionTarget.File, NotificationGate.reactionTarget(voice), "voice note")
        assertEquals(ReactionTarget.File, NotificationGate.reactionTarget(viewOnce), "view-once photo stays secret")
    }

    private fun attachmentRow(
        kind: MessageKind,
        contentType: String,
    ): MessageRow {
        val pointer =
            AttachmentPointer("a1", ByteArray(32), ByteArray(12), ByteArray(32), size = 10, contentType = contentType)
        return row(sender = SELF, kind = kind, body = null)
            .copy(attachments = listOf(StoredAttachment(0, pointer, AttachmentState.Ready)))
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        val STORED = EnvelopeOutcome.Ack(ReceiveResult.Stored("m1", startedCountdown = false))
        val REACTED = EnvelopeOutcome.Ack(ReceiveResult.ReactionStored("m1", PEER))
    }
}
