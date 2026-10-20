package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.conversation.LinkPreviews
import app.msgr.core.previews.PreviewDraft

/**
 * The draft's link preview above the composer row (MSGR-5.12-ANDROID), in the reply chip's shape: the link's host and
 * "Generate preview" while one is offered, "Generating preview…", the generated title and description, or the
 * failure with "Try again" — each with "Remove preview". Nothing here fetches anything: "Generate preview" is the one
 * event that does, and only through the route's PreviewController. Shown for no link, and for a removed preview,
 * not at all; Send stays enabled whatever this shows.
 */
@Composable
internal fun LinkPreviewChip(
    draft: PreviewDraft,
    actions: ConversationActions,
) {
    val url = draft.url ?: return
    if (draft is PreviewDraft.Removed) return
    val host = LinkPreviews.hostOf(url).orEmpty()
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.composerHorizontalPadding)
            .clip(RoundedCornerShape(MsgrDimens.previewCardCorner))
            .background(MsgrColors.surface)
            .padding(start = MsgrDimens.previewChipPadding)
            .testTag(ConversationTags.PREVIEW_CHIP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = host, style = MsgrTypography.quote, color = MsgrColors.accent, maxLines = 1)
            ChipDetail(draft)
        }
        if (draft is PreviewDraft.Available || draft is PreviewDraft.Failed) {
            GenerateButton(draft is PreviewDraft.Failed, host, actions)
        }
        RemoveButton(actions)
    }
}

/** The line under the host: the state, or the generated title and description. */
@Composable
private fun ChipDetail(draft: PreviewDraft) {
    when (draft) {
        is PreviewDraft.Loading -> Muted(stringResource(R.string.conversation_preview_loading))
        is PreviewDraft.Failed -> Muted(stringResource(R.string.conversation_preview_failed))
        is PreviewDraft.Loaded -> {
            draft.preview.title?.let {
                Text(
                    text = it,
                    style = MsgrTypography.quote,
                    fontWeight = FontWeight.SemiBold,
                    color = MsgrColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            draft.preview.description?.let { Muted(it) }
        }
        else -> Unit
    }
}

@Composable
private fun Muted(text: String) {
    Text(
        text = text,
        style = MsgrTypography.quote,
        color = MsgrColors.muted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** "Generate preview" (or "Try again" after a failure): a 44dp-tall text button. */
@Composable
private fun GenerateButton(
    retry: Boolean,
    host: String,
    actions: ConversationActions,
) {
    val label =
        stringResource(if (retry) R.string.conversation_preview_retry else R.string.conversation_preview_generate)
    val description = stringResource(R.string.conversation_preview_generate_for, host)
    Box(
        modifier =
        Modifier
            .heightIn(min = MinTouchTarget)
            .widthIn(min = MinTouchTarget)
            .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
            .clickable(role = Role.Button, onClickLabel = description, onClick = actions::onGeneratePreview)
            .padding(horizontal = MsgrDimens.previewChipPadding)
            .testTag(ConversationTags.PREVIEW_GENERATE),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.quote, fontWeight = FontWeight.SemiBold, color = MsgrColors.accent)
    }
}

/** "Remove preview": a 44dp square with the close glyph. */
@Composable
private fun RemoveButton(actions: ConversationActions) {
    val description = stringResource(R.string.conversation_preview_remove)
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.composerControlSize)
            .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
            .clickable(role = Role.Button, onClick = actions::onRemovePreview)
            .semantics { contentDescription = description }
            .testTag(ConversationTags.PREVIEW_REMOVE),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = ConversationIcons.close, contentDescription = null, tint = MsgrColors.muted)
    }
}
