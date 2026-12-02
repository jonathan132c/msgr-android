package app.msgr.android.ui.conversation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrSwitchVisual
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush

/**
 * "Add attachment"'s menu (MSGR-5.4-ANDROID): "Photos & videos" opens the system photo picker (PickVisualMedia) and
 * "File" the document picker (OpenDocument) — neither needs a storage permission.
 */
@Composable
internal fun AttachMenu(actions: ConversationActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.composerHorizontalPadding)
            .testTag(ConversationTags.ATTACH_MENU),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.composerGap),
    ) {
        val surface = SolidColor(MsgrColors.surface)
        SheetButton(R.string.conversation_attach_media, surface, MsgrColors.text, actions::onPickMedia)
        SheetButton(R.string.conversation_attach_file, surface, MsgrColors.text, actions::onPickFile)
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
) {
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
        picked.preview?.let {
            Image(
                bitmap = it,
                contentDescription = stringResource(R.string.conversation_photo),
                contentScale = ContentScale.Fit,
                modifier =
                Modifier.sizeIn(maxWidth = MsgrDimens.pickerPreviewSize, maxHeight = MsgrDimens.pickerPreviewSize),
            )
        }
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MinTouchTarget)
                .toggleable(value = picked.viewOnce, role = Role.Switch, onValueChange = actions::onToggleViewOnce),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.conversation_view_once_toggle),
                style = MsgrTypography.body,
                color = MsgrColors.text,
                modifier = Modifier.weight(1f),
            )
            // The shared switch drawing: an on track is the accent fade (MSGR-27.11-ANDROID).
            MsgrSwitchVisual(checked = picked.viewOnce)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.composerGap)) {
            val cancel = R.string.conversation_attach_cancel
            SheetButton(cancel, SolidColor(MsgrColors.surface2), MsgrColors.text, actions::onCancelPicked)
            SheetButton(R.string.conversation_send, accentFillBrush(), MsgrColors.onAccent, actions::onSendPicked)
        }
    }
}

/** A labelled 44dp-high button with the composer's corners. */
@Composable
private fun SheetButton(
    label: Int,
    background: Brush,
    ink: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .heightIn(min = MinTouchTarget)
            .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = MsgrDimens.composerFieldPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = stringResource(label), style = MsgrTypography.body, color = ink)
    }
}
