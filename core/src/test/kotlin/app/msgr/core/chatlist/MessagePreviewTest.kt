package app.msgr.core.chatlist

import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredAttachment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** MSGR-5.4-ANDROID's chat-list previews, end to end through [ChatListFormat.preview] as the chat list renders them. */
class MessagePreviewTest {
    private fun pointer(
        contentType: String,
        fileName: String? = null,
        durationMs: Long? = null,
        viewOnce: Boolean = false,
    ) = AttachmentPointer(
        attachmentId = "id",
        key = ByteArray(32),
        nonce = ByteArray(12),
        digest = ByteArray(32),
        size = 10,
        contentType = contentType,
        fileName = fileName,
        durationMs = durationMs,
        viewOnce = viewOnce,
    )

    private fun row(
        kind: MessageKind,
        vararg pointers: AttachmentPointer,
        body: String? = null,
    ) = MessageRow(
        id = "m",
        conversationId = "c",
        senderAci = "s",
        sentAt = 1,
        body = body,
        kind = kind,
        attachments = pointers.mapIndexed { i, p -> StoredAttachment(i, p, AttachmentState.Pending) },
    )

    /** What the chat list shows for [row] arriving from [sender] (null = sent by this device). */
    private fun line(
        row: MessageRow,
        sender: String? = null,
    ): String {
        val preview = checkNotNull(MessagePreview.of(row, sender)) { "no preview for ${row.kind}" }
        val conversation =
            ConversationRow(
                id = "c",
                previewKind = preview.kind.sql,
                previewText = preview.text,
                previewMeta = preview.metaJson,
            )
        return ChatListFormat.preview(conversation).text
    }

    /** MSGR-6.2-ANDROID: a group text that mentions this account. */
    @Test
    fun `a message mentioning you previews as @you and sets the mention badge`() {
        val mention = row(MessageKind.Text, body = "can you bring the minutes?").copy(mentionsSelf = true)
        val preview = checkNotNull(MessagePreview.of(mention, "Ines"))
        val conversation = ConversationRow(id = "c", previewMeta = preview.metaJson)

        assertEquals("@you: can you bring the minutes?", line(mention, "Ines"), "mention preview")
        assertEquals(true, ChatListFormat.hasMention(conversation), "the @ badge")
        assertEquals(false, ChatListFormat.hasMention(ConversationRow(id = "c")), "no badge without a mention")
    }

    @Test
    fun `a 3-second voice note previews as Voice message 0 03`() {
        val voice = row(MessageKind.Voice, pointer("audio/mp4", durationMs = 3_000), body = "3000")

        assertEquals("Voice message · 0:03", line(voice, "Mara"), "voice preview")
    }

    @Test
    fun `an incoming batch of images previews as Name sent N photos`() {
        val photos = row(MessageKind.Attachment, pointer("image/jpeg"), pointer("image/png"), pointer("image/jpeg"))

        assertEquals("Mara sent 3 photos", line(photos, "Mara"), "incoming photos")
        assertEquals("Sent 3 photos", line(photos), "own photos")
        assertEquals("Mara sent a photo", line(row(MessageKind.Attachment, pointer("image/jpeg")), "Mara"), "one photo")
    }

    @Test
    fun `a view-once photo never previews as more than Photo`() {
        val viewOnce = row(MessageKind.ViewOnce, pointer("image/jpeg", fileName = "beach.jpg", viewOnce = true))

        val preview = checkNotNull(MessagePreview.of(viewOnce, "Mara"))

        assertEquals("Photo", line(viewOnce, "Mara"), "view-once preview")
        assertEquals(PreviewKind.Text, preview.kind, "view-once preview kind")
        assertNull(preview.metaJson, "view-once preview meta")
    }

    @Test
    fun `a file previews as its name, and a mixed batch as its first file name`() {
        assertEquals("Lease.pdf", line(row(MessageKind.Attachment, pointer("application/pdf", "Lease.pdf"))), "file")
        assertEquals(
            "notes.txt",
            line(row(MessageKind.Attachment, pointer("image/jpeg"), pointer("text/plain", "notes.txt"))),
            "mixed batch",
        )
        assertEquals("File", line(row(MessageKind.Attachment, pointer("application/pdf"))), "unnamed file")
    }

    @Test
    fun `text and unsupported keep their previews and a timer change has none`() {
        assertEquals("hi", line(row(MessageKind.Text, body = "hi")), "text")
        assertEquals("Unsupported message", line(row(MessageKind.Unsupported)), "unsupported")
        assertNull(MessagePreview.of(row(MessageKind.TimerUpdate, body = "60"), null), "timer change")
    }

    @Test
    fun `call rows preview as Missed voice call and Voice call m ss`() {
        val missed = row(MessageKind.Call, body = CallRecord(CallOutcome.Missed, video = false).toBody())
        val ended = row(MessageKind.Call, body = CallRecord(CallOutcome.Ended, false, durationMs = 65_000).toBody())
        val video = row(MessageKind.Call, body = CallRecord(CallOutcome.Ended, true, durationMs = 3_000).toBody())

        assertEquals("Missed voice call", line(missed, "Mara"), "missed call preview")
        assertEquals(PreviewKind.MissedCall, MessagePreview.of(missed, "Mara")?.kind, "missed call preview kind")
        assertEquals("Voice call · 1:05", line(ended), "ended call preview")
        assertEquals(PreviewKind.EndedCall, MessagePreview.of(ended, null)?.kind, "ended call preview kind")
        assertEquals("Video call · 0:03", line(video), "ended video call preview")
        assertEquals("Voice call · 0:00", line(row(MessageKind.Call, body = "not a record")), "unreadable call body")
    }

    /** MSGR-8.7-ANDROID: declined and unanswered calls preview as their own wording; a callId changes nothing shown. */
    @Test
    fun `declined and unanswered call rows preview as their summary`() {
        val declined = row(MessageKind.Call, body = CallRecord(CallOutcome.Declined, false, callId = "d").toBody())
        val unanswered = row(MessageKind.Call, body = CallRecord(CallOutcome.Unanswered, true, callId = "u").toBody())
        val missed = row(MessageKind.Call, body = CallRecord(CallOutcome.Missed, false, callId = "m").toBody())

        assertEquals("Declined voice call", line(declined, "Mara"), "declined call preview")
        assertEquals(PreviewKind.Text, MessagePreview.of(declined, "Mara")?.kind, "declined call preview kind")
        assertEquals("Unanswered video call", line(unanswered), "unanswered call preview")
        assertEquals("Missed voice call", line(missed, "Mara"), "missed call with a callId")
    }

    @Test
    fun `a safety-number change notice has no preview`() {
        assertNull(MessagePreview.of(row(MessageKind.SafetyNumberChange), "Mara"), "safety-number notice")
    }

    /** MSGR-6.4-ANDROID: "You added Mara and Jonas" never replaces the group's last-message line. */
    @Test
    fun `a members-added row has no preview`() {
        val added = row(MessageKind.MembersAdded, body = """["Mara","Jonas"]""")
        assertNull(MessagePreview.of(added, null), "members-added row")
    }

    /** MSGR-6.4-ANDROID: the stored text reads back as the kind; an older build's unknown kind stays Unsupported. */
    @Test
    fun `members_added is stored as its own kind and an unknown kind reads as Unsupported`() {
        assertEquals(MessageKind.MembersAdded, MessageKind.fromSql("members_added"), "members_added")
        assertEquals(MessageKind.Unsupported, MessageKind.fromSql("members_removed"), "an unknown kind")
    }

    /**
     * MSGR-33.9-ANDROID: unlike a timer change, a screenshot-policy row IS the chat-list preview, reading exactly as
     * the conversation's row does — "You …" for this device's own row, "<Name> …" for an incoming one, the group's
     * own sentence for a member's system row.
     */
    @Test
    fun `a screenshot policy row previews as its own sentence`() {
        val on = row(MessageKind.ScreenshotPolicy, body = "true")
        val off = row(MessageKind.ScreenshotPolicy, body = "false")
        val group = row(MessageKind.GroupScreenshotPolicy, body = "true")

        assertEquals("You required screenshot blocking", line(on), "own row, on")
        assertEquals("You stopped requiring screenshot blocking", line(off), "own row, off")
        assertEquals("Mara requires screenshot blocking", line(on, sender = "Mara"), "incoming, on")
        assertEquals("Mara stopped requiring screenshot blocking", line(off, sender = "Mara"), "incoming, off")
        assertEquals(
            "Screenshot blocking is now required in this group",
            line(group, sender = "Tenants Union"),
            "a group's system row",
        )
        assertEquals("You required screenshot blocking", line(group), "the admin's own group row")
    }

    @Test
    fun `the screenshot kinds are stored as their own kinds`() {
        assertEquals(MessageKind.ScreenshotPolicy, MessageKind.fromSql("screenshot_policy"), "screenshot_policy")
        assertEquals(
            MessageKind.GroupScreenshotPolicy,
            MessageKind.fromSql("group_screenshot_policy"),
            "group_screenshot_policy",
        )
    }
}
