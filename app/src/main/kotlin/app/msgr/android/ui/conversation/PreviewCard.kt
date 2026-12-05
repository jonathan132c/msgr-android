package app.msgr.android.ui.conversation

import android.content.ActivityNotFoundException
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.conversation.LinkPreviews
import app.msgr.core.conversation.MessageLinks
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.LinkPreviewRows
import app.msgr.core.messaging.MessageRow

/**
 * A text's link-preview card inside its bubble (MSGR-5.12-ANDROID): the link's host, the title, an optional
 * description and — once its attachment row is Ready — the thumbnail, decrypted from the encrypted attachment store.
 * Everything shown came INSIDE the message: rendering contacts nobody (no linked site, no image host); the thumbnail
 * was downloaded from the relay like any attachment. A missing, still-downloading or failed thumbnail just leaves the
 * card without one.
 *
 * A tap opens the url through [LocalUriHandler] exactly as a link in the body does (MSGR-5.10's gate: re-checked by
 * [MessageLinks.openTarget] at the moment of opening, a missing browser swallowed, nothing logged). Drawn only while
 * the url is still one of the body's links ([LinkPreviews.matchesBody]), so an edit that removed the link drops the
 * card; a message without a preview renders exactly as before.
 */
@Composable
internal fun PreviewCard(
    message: MessageRow,
    outgoing: Boolean,
    images: AttachmentImages,
) {
    val preview = message.linkPreview ?: return
    if (!LinkPreviews.matchesBody(message.body.orEmpty(), preview.url)) return
    val uriHandler = LocalUriHandler.current
    val ink = if (outgoing) MsgrColors.onAccent else MsgrColors.text
    // MSGR-27.14-ANDROID: secondary text on the received bubble's recv fade is recvMuted.
    val muted = if (outgoing) MsgrColors.onAccentMuted else MsgrColors.recvMuted
    val id = message.id
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MsgrDimens.previewCardCorner))
            .background(if (outgoing) MsgrColors.quoteOnAccent else MsgrColors.quoteOnSurface)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.conversation_preview_open)) {
                openPreviewLink(uriHandler, preview.url)
            }.testTag(ConversationTags.previewCard(id)),
    ) {
        PreviewImage(message, images)
        Column(
            modifier =
            Modifier.padding(horizontal = MsgrDimens.previewCardHorizontal, vertical = MsgrDimens.previewCardVertical),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.previewCardGap),
        ) {
            LinkPreviews.hostOf(preview.url)?.let {
                Text(
                    text = it,
                    style = MsgrTypography.meta,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(ConversationTags.previewHost(id)),
                )
            }
            preview.title?.let {
                Text(
                    text = it,
                    style = MsgrTypography.quote,
                    fontWeight = FontWeight.SemiBold,
                    color = ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(ConversationTags.previewTitle(id)),
                )
            }
            preview.description?.let {
                Text(
                    text = it,
                    style = MsgrTypography.quote,
                    color = muted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(ConversationTags.previewDescription(id)),
                )
            }
        }
    }
}

/** The thumbnail once its attachment is Ready on this device; nothing before, after a failure, or when undecodable. */
@Composable
private fun PreviewImage(
    message: MessageRow,
    images: AttachmentImages,
) {
    val attachment = LinkPreviewRows.image(message)?.takeIf { it.state == AttachmentState.Ready } ?: return
    // Keyed on [images] too: the route swaps in the real loader once its runtime is up, and the load must run again.
    val bitmap by produceState<ImageBitmap?>(null, message.id, attachment.index, images) {
        value = images.load(message.id, attachment.index)
    }
    val image = bitmap ?: return
    Image(
        bitmap = image,
        contentDescription = stringResource(R.string.conversation_preview_image),
        contentScale = ContentScale.Crop,
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(max = MsgrDimens.previewImageMaxHeight)
            .testTag(ConversationTags.previewImage(message.id)),
    )
}

/** Opens [url] the way a tapped body link opens (the same re-check, the same swallowed "no browser"). */
internal fun openPreviewLink(
    uriHandler: UriHandler,
    url: String,
) {
    val target = MessageLinks.openTarget(url) ?: return
    try {
        uriHandler.openUri(target)
    } catch (_: IllegalArgumentException) {
        // AndroidUriHandler's "nothing can open this": the tap simply does nothing.
    } catch (_: ActivityNotFoundException) {
        // The same, from a handler that does not wrap startActivity's failure.
    }
}
