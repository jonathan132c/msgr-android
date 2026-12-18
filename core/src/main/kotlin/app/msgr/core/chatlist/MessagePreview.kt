package app.msgr.core.chatlist

import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.screenshots.ScreenshotPrivacy
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What a stored message turns the conversation's preview into: conversations.preview_kind, preview_text and
 * preview_meta, which [ChatListFormat.preview] reads back.
 */
data class MessagePreviewLine(
    val kind: PreviewKind,
    val text: String,
    val metaJson: String? = null,
) {
    /** The kind only: the text is message content. */
    override fun toString(): String = "MessagePreviewLine(kind=$kind)"
}

/**
 * The ONE rule for a message's chat-list preview (MSGR-5.4-ANDROID), shared by the in-memory store and msgr.db's
 * MessageDao so the two cannot disagree:
 *
 * - a voice note → [PreviewKind.Voice] with `durationMs` ("Voice message · 0:03");
 * - a view-once photo → the text "Photo" and nothing more, whatever it shows;
 * - only images → [PreviewKind.Photos] with `sender` (incoming only) and `count` ("Mara sent 3 photos");
 * - any other attachment → [PreviewKind.File] with the first file's `fileName` ("File" when it has none);
 * - text → its body; an unreadable document → "Unsupported message";
 * - a text that mentions this account (MSGR-6.2-ANDROID) → "@you: " before the body, and `mention: true` in the meta,
 *   which the chat list draws as the "@" badge;
 * - a call row (MSGR-8.2-ANDROID) → [PreviewKind.MissedCall] or [PreviewKind.EndedCall] ("Voice call · 1:05"), or
 *   (MSGR-8.7-ANDROID) the text "Declined voice call" / "Unanswered voice call".
 *
 * - a screenshot-privacy row (MSGR-33.9-ANDROID) → [PreviewKind.Text] with the row's own sentence
 *   ([ScreenshotPrivacy.sentence]: "You required screenshot blocking", "<Name> requires …", the group's), as the
 *   ticket asks, unlike a timer change.
 *
 * A timer change, a safety-number change notice (MSGR-2.6-ANDROID) and a "You added …" row (MSGR-6.4-ANDROID) have
 * no preview (null): none of them ever replaces the last message's line.
 */
object MessagePreview {
    /** The preview of a view-once photo: never more than this. */
    const val VIEW_ONCE_TEXT = "Photo"

    /** The text of a file attachment that carries no name. */
    const val FILE_TEXT = "File"

    /** What a preview that mentions this account starts with (MSGR-6.2-ANDROID). */
    const val MENTION_PREFIX = "@you: "

    private val MENTION_META = buildJsonObject { put("mention", true) }.toString()

    /** The preview [row] gives; [senderName] names an incoming row's sender (null for this device's own messages). */
    // detekt CyclomaticComplexMethod: one `when` over every message kind — the preview rule's table.
    @Suppress("CyclomaticComplexMethod")
    fun of(
        row: MessageRow,
        senderName: String?,
    ): MessagePreviewLine? = when (row.kind) {
        MessageKind.TimerUpdate -> null
        MessageKind.SafetyNumberChange -> null
        MessageKind.MembersAdded -> null
        // MSGR-23.5-ANDROID: a story reaction is a system row, like MembersAdded: never the chat-list preview.
        MessageKind.StoryReaction -> null
        // MSGR-33.9-ANDROID: the screenshot rows' preview is the row's own sentence (the ticket asks for it, unlike a
        // timer change); a null [senderName] is this account's own row.
        MessageKind.ScreenshotPolicy, MessageKind.GroupScreenshotPolicy ->
            MessagePreviewLine(
                PreviewKind.Text,
                ScreenshotPrivacy.sentence(row.kind, ScreenshotPrivacy.requiredOf(row.body), senderName),
            )
        MessageKind.Text ->
            if (row.mentionsSelf) {
                MessagePreviewLine(PreviewKind.Text, MENTION_PREFIX + row.body.orEmpty(), MENTION_META)
            } else {
                MessagePreviewLine(PreviewKind.Text, row.body.orEmpty())
            }
        MessageKind.Unsupported -> MessagePreviewLine(PreviewKind.Text, MessageKind.UNSUPPORTED_TEXT)
        MessageKind.ViewOnce -> MessagePreviewLine(PreviewKind.Text, VIEW_ONCE_TEXT)
        MessageKind.Voice -> {
            val duration = row.body?.toLongOrNull() ?: row.attachments.firstOrNull()?.pointer?.durationMs ?: 0L
            MessagePreviewLine(PreviewKind.Voice, "", buildJsonObject { put("durationMs", duration) }.toString())
        }
        MessageKind.Attachment -> attachments(row, senderName)
        MessageKind.Call -> call(row)
    }

    /**
     * A call row (MSGR-8.2-ANDROID): missed → [PreviewKind.MissedCall], ended → [PreviewKind.EndedCall] with its
     * `durationMs`; `video: true` only for a video call. Declined and unanswered (MSGR-8.7-ANDROID) → their summary
     * as plain text ("Declined voice call"), which every build renders as it is. An unreadable body reads as an ended
     * voice call of 0:00.
     */
    private fun call(row: MessageRow): MessagePreviewLine {
        val record = CallRecord.fromBody(row.body) ?: CallRecord(CallOutcome.Ended, video = false)
        if (record.outcome == CallOutcome.Declined || record.outcome == CallOutcome.Unanswered) {
            return MessagePreviewLine(PreviewKind.Text, record.summary())
        }
        val missed = record.outcome == CallOutcome.Missed
        val meta =
            buildJsonObject {
                if (!missed) put("durationMs", record.durationMs)
                if (record.video) put("video", true)
            }
        val kind = if (missed) PreviewKind.MissedCall else PreviewKind.EndedCall
        return MessagePreviewLine(kind, record.summary(), meta.takeIf { it.isNotEmpty() }?.toString())
    }

    private fun attachments(
        row: MessageRow,
        senderName: String?,
    ): MessagePreviewLine {
        val pointers = row.attachments.map { it.pointer }
        if (pointers.isNotEmpty() && pointers.all { it.isImage }) {
            val meta =
                buildJsonObject {
                    senderName?.takeIf { it.isNotBlank() }?.let { put("sender", it) }
                    put("count", pointers.size)
                }
            return MessagePreviewLine(PreviewKind.Photos, "", meta.toString())
        }
        val name = pointers.firstNotNullOfOrNull { it.fileName }
        val meta = name?.let { buildJsonObject { put("fileName", it) }.toString() }
        return MessagePreviewLine(PreviewKind.File, name ?: FILE_TEXT, meta)
    }
}
