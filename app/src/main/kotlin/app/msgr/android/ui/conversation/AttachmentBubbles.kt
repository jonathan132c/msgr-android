package app.msgr.android.ui.conversation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredAttachment

/**
 * A view-once photo's row (MSGR-5.4-ANDROID), the dashed accent pill of the artboard. The sender reads "View-once
 * photo · sent" (it keeps no copy); the receiver reads "View-once photo", tappable once downloaded, then "Photo viewed"
 * after the viewer closes; a download that failed reads "Couldn't open attachment".
 */
@Composable
internal fun ViewOnceRow(
    message: MessageRow,
    outgoing: Boolean,
    actions: ConversationActions,
) {
    val state = message.attachments.firstOrNull()?.state ?: AttachmentState.Pending
    val label =
        when {
            outgoing -> R.string.conversation_view_once_sent
            state == AttachmentState.Viewed -> R.string.conversation_photo_viewed
            state == AttachmentState.Failed -> R.string.conversation_attachment_failed
            else -> R.string.conversation_view_once
        }
    val openable = !outgoing && state == AttachmentState.Ready
    val corner = with(LocalDensity.current) { MsgrDimens.bubbleCorner.toPx() }
    val ink = if (state == AttachmentState.Ready || outgoing) MsgrColors.accent else MsgrColors.muted
    Row(
        modifier =
        Modifier
            .height(MsgrDimens.viewOnceHeight)
            .clip(RoundedCornerShape(MsgrDimens.bubbleCorner))
            .clickable(enabled = openable, role = Role.Button) { actions.onOpenViewOnce(message) }
            .drawBehind {
                val dash = MsgrDimens.viewOnceDash.toPx()
                drawRoundRect(
                    color = ink,
                    cornerRadius = CornerRadius(corner),
                    style =
                    Stroke(
                        width = MsgrDimens.viewOnceBorder.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
                    ),
                )
            }.padding(start = MsgrDimens.viewOnceStartPadding, end = MsgrDimens.viewOnceEndPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.viewOnceGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = ConversationIcons.viewOnce, contentDescription = null, tint = ink)
        Text(text = stringResource(label), style = MsgrTypography.body, color = ink)
    }
}

/** Photos and files (MSGR-5.4-ANDROID): each attachment by its state, then the time. */
@Composable
internal fun AttachmentBubble(
    message: MessageRow,
    outgoing: Boolean,
    images: AttachmentImages,
    format: ConversationFormat,
) {
    Column(
        modifier =
        Modifier
            .widthIn(max = MsgrDimens.bubbleMaxWidth)
            .clip(if (outgoing) outgoingShape else incomingShape)
            .background(if (outgoing) MsgrColors.accent else MsgrColors.surface2)
            .padding(MsgrDimens.outgoingBubblePadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.outgoingBubbleGap),
    ) {
        val ink = if (outgoing) MsgrColors.onAccent else MsgrColors.text
        message.attachments.forEach { attachment ->
            when {
                attachment.state == AttachmentState.Failed -> Note(R.string.conversation_attachment_failed, ink)
                attachment.state == AttachmentState.Pending -> Note(R.string.conversation_attachment_loading, ink)
                attachment.pointer.isImage -> Photo(message.id, attachment, images)
                else -> FileRow(attachment, ink)
            }
        }
        Text(
            text = if (outgoing) format.outgoingMeta(message) else format.time(message.sentAt),
            style = MsgrTypography.meta,
            color = if (outgoing) MsgrColors.onAccentMuted else MsgrColors.muted,
            modifier = Modifier.align(Alignment.End),
        )
    }
}

/** A stored photo, decrypted into memory for display; nothing while it loads or when it cannot be decoded. */
@Composable
private fun Photo(
    messageId: String,
    attachment: StoredAttachment,
    images: AttachmentImages,
) {
    val bitmap by produceState<ImageBitmap?>(null, messageId, attachment.index, images) {
        value = images.load(messageId, attachment.index)
    }
    val image = bitmap ?: return
    Image(
        bitmap = image,
        contentDescription = stringResource(R.string.conversation_photo),
        contentScale = ContentScale.Fit,
        modifier = Modifier.sizeIn(maxWidth = MsgrDimens.photoMaxSize, maxHeight = MsgrDimens.photoMaxSize),
    )
}

/** A file: the page glyph and its name ("File" when it has none). */
@Composable
private fun FileRow(
    attachment: StoredAttachment,
    ink: Color,
) {
    Row(
        modifier = Modifier.heightIn(min = MsgrDimens.fileRowHeight).padding(horizontal = MsgrDimens.fileRowPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.viewOnceGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = ConversationIcons.file, contentDescription = null, tint = ink)
        Text(
            text = attachment.pointer.fileName ?: stringResource(R.string.conversation_file),
            style = MsgrTypography.body,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A one-line state note in place of an attachment ("Downloading attachment", "Couldn't open attachment"). */
@Composable
private fun Note(
    text: Int,
    ink: Color,
) {
    Box(modifier = Modifier.heightIn(min = MinTouchTarget), contentAlignment = Alignment.CenterStart) {
        Text(
            text = stringResource(text),
            style = MsgrTypography.body,
            color = ink,
            modifier = Modifier.padding(horizontal = MsgrDimens.fileRowPadding),
        )
    }
}
