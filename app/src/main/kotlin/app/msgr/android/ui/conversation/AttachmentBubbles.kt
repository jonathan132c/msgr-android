package app.msgr.android.ui.conversation

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.remember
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
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.recvFillBrush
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

/**
 * Photos and files (MSGR-5.4-ANDROID): each attachment by its state, then the time. MSGR-5.8-ANDROID: a photo — its
 * thumbnail, or the note standing in for it while it downloads, after a failed download or when it cannot be shown —
 * opens the zoomable image viewer on tap ([ConversationActions.onOpenImage]); a file does not. MSGR-5.14-ANDROID: a GIF
 * plays animated and looping ([GifBubble]), and one whose bytes do not decode shows as a file; the dispatch is
 * [AttachmentBubbleKind].
 */
@Composable
internal fun AttachmentBubble(
    message: MessageRow,
    outgoing: Boolean,
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
) {
    val shape = if (outgoing) outgoingShape else incomingShape
    Column(
        modifier =
        Modifier
            .widthIn(max = MsgrDimens.bubbleMaxWidth)
            // MSGR-27.2-ANDROID: a sent bubble's fill grows 1dp while held (drawn before the clip); received stays.
            // MSGR-27.14-ANDROID: a received bubble is the received-bubble (recv) fade.
            .pressFill(if (outgoing) accentFillBrush() else recvFillBrush(), shape, enabled = outgoing)
            .clip(shape)
            .padding(MsgrDimens.outgoingBubblePadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.outgoingBubbleGap),
    ) {
        val ink = if (outgoing) MsgrColors.onAccent else MsgrColors.text
        message.attachments.forEach { AttachmentContent(message, it, state, actions, ink) }
        Text(
            text = if (outgoing) format.outgoingMeta(message) else format.time(message.sentAt),
            style = MsgrTypography.meta,
            color = if (outgoing) MsgrColors.onAccentMuted else MsgrColors.recvMuted,
            modifier = Modifier.align(Alignment.End),
        )
    }
}

/**
 * A stored photo, decrypted into memory for display. [onOpen] opens it in the image viewer.
 */
@Composable
private fun AttachmentContent(
    message: MessageRow,
    attachment: StoredAttachment,
    state: ConversationUiState,
    actions: ConversationActions,
    ink: Color,
) {
    val open =
        { actions.onOpenImage(message, attachment.index) }.takeIf {
            ImageViewerState.viewable(message, attachment.index)
        }
    val videos = state.videos
    if (attachment.state == AttachmentState.Ready && attachment.pointer.isVideo && videos != null) {
        ConversationVideo(message.id, attachment, videos)
        return
    }
    when (AttachmentBubbleKind.of(attachment)) {
        AttachmentBubbleKind.Failed -> Note(R.string.conversation_attachment_failed, ink, open)
        AttachmentBubbleKind.Pending ->
            if (open != null) {
                PhotoLoadingTile(
                    R.string.conversation_image_loading,
                    Modifier.openOnClick(stringResource(R.string.conversation_open_image), open),
                )
            } else {
                Note(R.string.conversation_attachment_loading, ink)
            }
        AttachmentBubbleKind.AnimatedGif -> GifBubble(message.id, attachment, state.gifs, ink, open)
        AttachmentBubbleKind.Photo -> Photo(message.id, attachment, state.images, ink, open)
        AttachmentBubbleKind.File -> FileRow(attachment, ink)
    }
}

@Composable
private fun Photo(
    messageId: String,
    attachment: StoredAttachment,
    images: AttachmentImages,
    ink: Color,
    onOpen: (() -> Unit)?,
) {
    val thumbnail by produceState<Thumbnail>(Thumbnail.Loading, messageId, attachment.index) {
        value = images.load(messageId, attachment.index)?.let { Thumbnail.Shown(it) } ?: Thumbnail.Unavailable
    }
    when (val shown = thumbnail) {
        Thumbnail.Loading -> PhotoLoadingTile(R.string.conversation_image_loading)
        Thumbnail.Unavailable -> Note(R.string.conversation_image_unavailable, ink, onOpen)
        is Thumbnail.Shown ->
            Image(
                bitmap = shown.bitmap,
                contentDescription = stringResource(R.string.conversation_photo),
                contentScale = ContentScale.Fit,
                modifier =
                Modifier
                    .sizeIn(maxWidth = MsgrDimens.photoMaxSize, maxHeight = MsgrDimens.photoMaxSize)
                    .openOnClick(stringResource(R.string.conversation_open_image), onOpen),
            )
    }
}

/**
 * A stored GIF (MSGR-5.14-ANDROID), decrypted and decoded into memory, playing in a loop while the bubble is composed;
 * a progress tile while it loads, and the generic file row ([FileRow]) if it cannot be decoded.
 * [onOpen] opens its first frame in the image viewer.
 */
@Composable
private fun GifBubble(
    messageId: String,
    attachment: StoredAttachment,
    gifs: AttachmentGifs,
    ink: Color,
    onOpen: (() -> Unit)?,
) {
    val load by produceState<GifLoad<Drawable>>(GifLoad.Loading, messageId, attachment.index) {
        value = gifs.load(messageId, attachment.index)
    }
    val shown = load
    // MSGR-11.68-ANDROID: "Remove animations" (animator duration scale 0) shows the first frame, still.
    val motionEnabled = rememberMotionEnabled()
    when (AttachmentBubbleKind.shownAs(shown)) {
        null -> PhotoLoadingTile(R.string.conversation_image_loading)
        AttachmentBubbleKind.AnimatedGif ->
            if (shown is GifLoad.Playing) {
                val painter = remember(shown, motionEnabled) { GifPainter(shown.image, motionEnabled) }
                Image(
                    painter = painter,
                    contentDescription = stringResource(R.string.conversation_gif),
                    contentScale = ContentScale.Fit,
                    modifier =
                    Modifier
                        .sizeIn(maxWidth = MsgrDimens.photoMaxSize, maxHeight = MsgrDimens.photoMaxSize)
                        .openOnClick(stringResource(R.string.conversation_open_image), onOpen),
                )
            }
        else -> FileRow(attachment, ink)
    }
}

/** A photo thumbnail's load: still decoding, decoded, or not decodable. */
private sealed interface Thumbnail {
    data object Loading : Thumbnail

    data object Unavailable : Thumbnail

    class Shown(
        val bitmap: ImageBitmap,
    ) : Thumbnail
}

/** Opens the image viewer on tap, with [label] for accessibility services; nothing when [onOpen] is null. */
private fun Modifier.openOnClick(
    label: String,
    onOpen: (() -> Unit)?,
): Modifier = if (onOpen == null) this else clickable(onClickLabel = label, role = Role.Button, onClick = onOpen)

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

/**
 * A one-line state note in place of an attachment ("Downloading attachment", "Couldn't open attachment"); a photo's
 * note opens the image viewer on tap ([onOpen], MSGR-5.8-ANDROID), which shows the same state full screen.
 */
@Composable
private fun Note(
    text: Int,
    ink: Color,
    onOpen: (() -> Unit)? = null,
) {
    Box(
        modifier =
        Modifier
            .heightIn(min = MinTouchTarget)
            .openOnClick(stringResource(R.string.conversation_open_image), onOpen),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = stringResource(text),
            style = MsgrTypography.body,
            color = ink,
            modifier = Modifier.padding(horizontal = MsgrDimens.fileRowPadding),
        )
    }
}
