package app.msgr.android.ui.chatlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.warnFillBrush

/**
 * The delete confirmation (MSGR-3.14-ANDROID, the Folders artboard's dialog): 'Delete "<name>"?', what happens to the
 * chats, the destructive "Delete folder" and "Cancel". Only [onConfirm] writes anything; Cancel, a scrim tap and Back
 * all go to [onCancel]. Public so the chip's folder menu (MSGR-3.15-ANDROID) opens the same sheet.
 */
@Composable
fun DeleteFolderSheet(
    name: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    FolderSheet(onDismiss = onCancel, tag = ChatFoldersTags.DELETE_SHEET) {
        SheetTitle(stringResource(R.string.folders_delete_title, name))
        Text(
            text = stringResource(R.string.folders_delete_body),
            style = MsgrTypography.backupsIntro,
            color = MsgrColors.muted,
        )
        val confirm = stringResource(R.string.folders_delete_confirm)
        // The warn fade with white ink (MSGR-27.9-ANDROID).
        SheetButton(confirm, warnFillBrush(), MsgrColors.onWarn, onConfirm)
        // MSGR-27.18-ANDROID: Cancel is a secondary button, the neutral fade.
        SheetButton(stringResource(R.string.folders_cancel), neutralFillBrush(), MsgrColors.text, onCancel)
    }
}

/**
 * The name sheet for "Create folder" and "Edit <name>" (MSGR-3.14-ANDROID): one field, prefilled with the current
 * name when renaming, Save and Cancel; [FolderNameSheetUi.problem] is the field's error (supporting text + error
 * semantics, announced politely — MSGR-11.49-ANDROID). The ticket calls it an
 * existing sheet, but none existed before this ticket, so it is built here in the delete sheet's style. Public for
 * MSGR-3.15-ANDROID's "Edit folder".
 */
@Composable
fun FolderNameSheet(
    sheet: FolderNameSheetUi,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = (sheet.mode as? FolderNameMode.Rename)?.from.orEmpty()
    var name by remember(sheet.mode) { mutableStateOf(initial) }
    val title = if (sheet.mode is FolderNameMode.Rename) R.string.folders_rename_title else R.string.folders_create
    val problem = sheet.problem?.let { stringResource(it) }
    FolderSheet(onDismiss = onDismiss, tag = ChatFoldersTags.NAME_SHEET) {
        SheetTitle(stringResource(title))
        // MSGR-11.49-ANDROID: the refusal is the field's own error — its supporting text, its error semantics (so
        // TalkBack reads it with the field) and a polite live region (so it is announced when Save is refused).
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.folders_name_label)) },
            isError = problem != null,
            supportingText =
            problem?.let { message ->
                {
                    Text(
                        text = message,
                        style = MsgrTypography.caption,
                        color = MsgrColors.warn,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            textStyle = MsgrTypography.body,
            modifier =
            Modifier
                .fillMaxWidth()
                .testTag(ChatFoldersTags.NAME_FIELD)
                .semantics { problem?.let { error(it) } },
        )
        SheetButton(stringResource(R.string.folders_save), accentFillBrush(), MsgrColors.onAccent) { onSubmit(name) }
        val cancel = stringResource(R.string.folders_cancel)
        SheetButton(cancel, neutralFillBrush(), MsgrColors.text, onDismiss)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderSheet(
    onDismiss: () -> Unit,
    tag: String,
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MsgrColors.surface,
        scrimColor = MsgrColors.sheetScrim,
        shape = RoundedCornerShape(topStart = MsgrDimens.folderSheetCorner, topEnd = MsgrDimens.folderSheetCorner),
        dragHandle = null,
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .testTag(tag)
                .padding(
                    start = MsgrDimens.screenHorizontalPadding,
                    end = MsgrDimens.screenHorizontalPadding,
                    top = MsgrDimens.folderSheetTopPadding,
                    bottom = MsgrDimens.folderSheetBottomPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.folderSheetGap),
        ) {
            content()
        }
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text = text,
        style = MsgrTypography.sheetTitle,
        color = MsgrColors.text,
        modifier = Modifier.semantics { heading() },
    )
}

/** A full-width 52dp sheet button with 18dp corners. */
@Composable
private fun SheetButton(
    label: String,
    container: Brush,
    content: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.primaryButtonHeight)
            // MSGR-27.2-ANDROID: the fill grows 1dp while held, unclipped.
            .pressFill(container, RoundedCornerShape(MsgrDimens.primaryButtonCorner))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.bodyStrong, color = content)
    }
}
