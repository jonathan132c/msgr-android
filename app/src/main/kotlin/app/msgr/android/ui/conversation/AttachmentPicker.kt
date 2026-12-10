package app.msgr.android.ui.conversation

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrSwitchVisual
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill

@Composable
internal fun ComposerAttachmentPanel(
    composer: ComposerState,
    actions: ConversationActions,
) {
    val sendingPhoto = composer.sendingPhoto
    val picked = composer.picked
    when {
        picked != null -> PickedSheet(picked, actions, isSending = false, canSend = sendingPhoto == null)
        sendingPhoto != null && composer.showsSendingPhoto ->
            PickedSheet(sendingPhoto, actions, isSending = true, canSend = false)
        sendingPhoto != null ->
            PhotoProgressLabel(
                R.string.conversation_sending_photo,
                Modifier.padding(horizontal = MsgrDimens.composerHorizontalPadding),
            )
        composer.attachMenuOpen -> AttachMenu(actions)
    }
}

/**
 * "Add attachment"'s menu (MSGR-5.4-ANDROID): "Add photo" opens the system photo picker (PickVisualMedia) and
 * "File" the document picker (OpenDocument). Send video uses a videos-only picker.
 */
@Composable
internal fun AttachMenu(actions: ConversationActions) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.composerHorizontalPadding)
            .testTag(ConversationTags.ATTACH_MENU),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.composerGap),
    ) {
        // MSGR-27.18-ANDROID: secondary buttons are the neutral fade.
        val neutral = neutralFillBrush()
        SheetButton(R.string.conversation_attach_media, neutral, MsgrColors.text, actions::onPickMedia)
        SheetButton(R.string.conversation_send_video, neutral, MsgrColors.text, actions::onPickVideo)
        SheetButton(R.string.conversation_attach_file, neutral, MsgrColors.text, actions::onPickFile)
    }
}

/**
 * The picked photo's preview sheet: the photo, a "View once" switch (sets viewOnce on its pointer), Cancel and Send.
 * The preview is decoded into memory by the route; nothing here touches disk.
 */
@Composable
internal fun PickedSheet(
    picked: PickedPhoto,
    actions: ConversationActions,
    isSending: Boolean,
    canSend: Boolean,
) {
    // MSGR-27.2-ANDROID: the "View once" row's presses also grow its on switch.
    val viewOncePress = remember { MutableInteractionSource() }
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.composerHorizontalPadding)
            .clip(RoundedCornerShape(MsgrDimens.quoteCorner))
            .background(MsgrColors.surface)
            .padding(MsgrDimens.pickerSheetPadding)
            .testTag(ConversationTags.PICKED_SHEET),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.pickerGap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PickedPhotoPreview(picked, isSending)
        if (!isSending) {
            ViewOnceSwitch(picked, actions, viewOncePress)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.composerGap)) {
            val cancel = if (isSending) R.string.conversation_back_to_chat else R.string.conversation_attach_cancel
            SheetButton(cancel, neutralFillBrush(), MsgrColors.text, actions::onCancelPicked)
            if (!isSending) {
                SheetButton(
                    R.string.conversation_send,
                    accentFillBrush(),
                    MsgrColors.onAccent,
                    actions::onSendPicked,
                    enabled = canSend && !picked.preparing,
                )
            }
        }
    }
}

@Composable
private fun PickedPhotoPreview(
    picked: PickedPhoto,
    isSending: Boolean,
) {
    val preview = picked.preview
    when {
        preview != null -> Box(contentAlignment = Alignment.Center) {
            Image(
                bitmap = preview,
                contentDescription = stringResource(R.string.conversation_photo),
                contentScale = ContentScale.Fit,
                modifier =
                Modifier.sizeIn(maxWidth = MsgrDimens.pickerPreviewSize, maxHeight = MsgrDimens.pickerPreviewSize),
            )
            if (isSending) {
                PhotoProgress(
                    label = R.string.conversation_sending_photo,
                    modifier = Modifier.size(MsgrDimens.photoProgressBadge)
                        .background(Color.Black.copy(alpha = 0.65f), CircleShape),
                    color = Color.White,
                )
            }
        }
        picked.preparing -> PhotoLoadingTile(R.string.conversation_preparing_photo)
        isSending -> PhotoLoadingTile(R.string.conversation_sending_photo)
        else -> Text(stringResource(R.string.conversation_image_unavailable), style = MsgrTypography.meta)
    }
    if (isSending) {
        Text(
            stringResource(R.string.conversation_sending_photo),
            modifier = Modifier.clearAndSetSemantics {},
            style = MsgrTypography.meta,
            color = MsgrColors.text,
        )
    }
}

@Composable
private fun ViewOnceSwitch(
    picked: PickedPhoto,
    actions: ConversationActions,
    viewOncePress: MutableInteractionSource,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .toggleable(
                value = picked.viewOnce,
                interactionSource = viewOncePress,
                indication = LocalIndication.current,
                role = Role.Switch,
                onValueChange = actions::onToggleViewOnce,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.conversation_view_once_toggle),
            style = MsgrTypography.body,
            color = MsgrColors.text,
            modifier = Modifier.weight(1f),
        )
        // The shared switch drawing: an on track is the accent fade (MSGR-27.11-ANDROID).
        MsgrSwitchVisual(checked = picked.viewOnce, interactions = viewOncePress)
    }
}

/** A labelled 44dp-high button with the composer's corners; its fill grows 1dp while held (MSGR-27.2-ANDROID). */
@Composable
private fun SheetButton(
    label: Int,
    background: Brush,
    ink: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier =
        Modifier
            .heightIn(min = MinTouchTarget)
            .pressFill(background, RoundedCornerShape(MsgrDimens.composerControlCorner))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = MsgrDimens.composerFieldPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(label),
            style = MsgrTypography.body,
            color = if (enabled) ink else ink.copy(alpha = 0.6f),
        )
    }
}
