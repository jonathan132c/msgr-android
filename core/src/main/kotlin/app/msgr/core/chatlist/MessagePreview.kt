package app.msgr.core.chatlist

import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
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
 *   which the chat list draws as the "@" badge.
 *
 * A timer change and a safety-number change notice (MSGR-2.6-ANDROID) have no preview (null): neither ever
 * replaces the last message's line.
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
    fun of(
        row: MessageRow,
        senderName: String?,
    ): MessagePreviewLine? = when (row.kind) {
        MessageKind.TimerUpdate -> null
        MessageKind.SafetyNumberChange -> null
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
