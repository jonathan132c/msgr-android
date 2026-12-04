package app.msgr.android.ui.contact

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.contactProfileRowMinHeight
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.nicknameButtonCorner
import app.msgr.android.ui.theme.nicknameButtonGap
import app.msgr.android.ui.theme.nicknameButtonHeight
import app.msgr.android.ui.theme.nicknameFieldBorder
import app.msgr.android.ui.theme.nicknameFieldCorner
import app.msgr.android.ui.theme.nicknameFieldFocusedBorder
import app.msgr.android.ui.theme.nicknameFieldHeight
import app.msgr.android.ui.theme.nicknameFieldPadding
import app.msgr.android.ui.theme.nicknameLabelGap
import app.msgr.android.ui.theme.nicknamePreviewCorner
import app.msgr.android.ui.theme.nicknamePreviewGap
import app.msgr.android.ui.theme.nicknamePreviewPadding
import app.msgr.android.ui.theme.nicknamePreviewTile
import app.msgr.android.ui.theme.nicknameSheetBottomPadding
import app.msgr.android.ui.theme.nicknameSheetCorner
import app.msgr.android.ui.theme.nicknameSheetGap
import app.msgr.android.ui.theme.nicknameSheetPadding
import app.msgr.android.ui.theme.pressFill
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.profile.ContactTitle
import app.msgr.core.profile.NicknameRules

/**
 * The nickname sheet (MSGR-18.4-ANDROID; the claude.ai artboard is its visual reference, built here from the ticket's
 * copy in FolderSheets' bottom-sheet style): "Nickname for <[nicknamedName]>", the copy saying only you see it and
 * <first name> is never told, the NICKNAME label, the field pre-filled with [current] — accent border while focused,
 * a live "<n>/32" counter, and no 33rd user-perceived character ([NicknameRules.clamp], the one rule) — the "Preview in
 * your chat list" card (initials tile and name exactly as ChatListFormat renders them), "Save nickname" (disabled while
 * the trimmed field is empty or unchanged), "Cancel", and "Remove nickname" in the warning colour only while [current]
 * is set. Without a known [nicknamedName], the title and body are generic; [previewTitle] still supplies the
 * empty-field display preview. Stateless but for the field; every value lives in MsgrDimens' Nickname block, Colors
 * and Type.
 */
// detekt LongMethod: the sheet is one column of the artboard's blocks, top to bottom.
// LongParameterList: identity copy and the display preview have separate inputs, beside the value and three actions.
@Suppress("LongMethod", "LongParameterList")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NicknameSheet(
    current: String?,
    nicknamedName: String?,
    previewTitle: String,
    onSave: (String) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(current) { mutableStateOf(current.orEmpty()) }
    val identityName = nicknamedName?.trim()?.takeIf { it.isNotEmpty() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MsgrColors.surface,
        scrimColor = MsgrColors.sheetScrim,
        shape = RoundedCornerShape(topStart = MsgrDimens.nicknameSheetCorner, topEnd = MsgrDimens.nicknameSheetCorner),
        dragHandle = null,
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .testTag(ContactProfileTags.NICKNAME_SHEET)
                .padding(
                    start = MsgrDimens.nicknameSheetPadding,
                    end = MsgrDimens.nicknameSheetPadding,
                    top = MsgrDimens.nicknameSheetPadding,
                    bottom = MsgrDimens.nicknameSheetBottomPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.nicknameSheetGap),
        ) {
            Text(
                text =
                if (identityName == null) {
                    stringResource(R.string.nickname_sheet_title_generic)
                } else {
                    stringResource(R.string.nickname_sheet_title, identityName)
                },
                style = MsgrTypography.sheetTitle,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text =
                if (identityName == null) {
                    stringResource(R.string.nickname_sheet_body_generic)
                } else {
                    stringResource(R.string.nickname_sheet_body, ContactTitle.firstName(identityName))
                },
                style = MsgrTypography.note,
                color = MsgrColors.muted,
            )
            NicknameField(text) { text = NicknameRules.clamp(it) }
            PreviewCard(text.trim().ifEmpty { previewTitle })
            Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.nicknameButtonGap)) {
                SheetButton(
                    label = stringResource(R.string.nickname_save),
                    container = accentFillBrush(),
                    content = MsgrColors.onAccent,
                    tag = ContactProfileTags.NICKNAME_SAVE,
                    enabled = NicknameRules.canSave(text, current),
                ) { onSave(text) }
                // MSGR-27.18-ANDROID: the secondary buttons (Cancel, Remove) are the neutral fade.
                SheetButton(
                    label = stringResource(R.string.nickname_cancel),
                    container = neutralFillBrush(),
                    content = MsgrColors.text,
                    tag = ContactProfileTags.NICKNAME_CANCEL,
                    onClick = onDismiss,
                )
                if (current != null) {
                    SheetButton(
                        label = stringResource(R.string.nickname_remove),
                        container = neutralFillBrush(),
                        content = MsgrColors.warn,
                        tag = ContactProfileTags.NICKNAME_REMOVE,
                        onClick = onRemove,
                    )
                }
            }
        }
    }
}

/** The NICKNAME label over the field, the live "<n>/32" counter beside it; the border turns accent while focused. */
@Composable
private fun NicknameField(
    text: String,
    onChange: (String) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val label = stringResource(R.string.nickname_label)
    Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.nicknameLabelGap)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MsgrTypography.sectionHeader, color = MsgrColors.muted, modifier = Modifier.weight(1f))
            Text(
                text = stringResource(R.string.nickname_counter, NicknameRules.length(text), NicknameRules.MAX_CHARS),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                modifier = Modifier.testTag(ContactProfileTags.NICKNAME_COUNTER),
            )
        }
        BasicTextField(
            value = text,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MsgrTypography.body.copy(color = MsgrColors.text),
            cursorBrush = SolidColor(MsgrColors.accent),
            keyboardOptions =
            KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MsgrDimens.nicknameFieldHeight)
                .border(
                    width = if (focused) MsgrDimens.nicknameFieldFocusedBorder else MsgrDimens.nicknameFieldBorder,
                    color = if (focused) MsgrColors.accent else MsgrColors.border,
                    shape = RoundedCornerShape(MsgrDimens.nicknameFieldCorner),
                ).onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = label }
                .testTag(ContactProfileTags.NICKNAME_FIELD),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier.padding(horizontal = MsgrDimens.nicknameFieldPadding),
                    contentAlignment = Alignment.CenterStart,
                ) { inner() }
            },
        )
    }
}

/** "Preview in your chat list": the initials tile and the name as the chat list would show them after Save. */
@Composable
private fun PreviewCard(name: String) {
    Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.nicknameLabelGap)) {
        Text(stringResource(R.string.nickname_preview), style = MsgrTypography.caption, color = MsgrColors.muted)
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(MsgrDimens.nicknamePreviewCorner))
                .background(MsgrColors.background)
                .padding(MsgrDimens.nicknamePreviewPadding)
                .semantics(mergeDescendants = true) {}
                .testTag(ContactProfileTags.NICKNAME_PREVIEW),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.nicknamePreviewGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                Modifier
                    .size(MsgrDimens.nicknamePreviewTile)
                    .clip(RoundedCornerShape(MsgrDimens.nicknamePreviewCorner))
                    .background(MsgrColors.avatarTile),
                contentAlignment = Alignment.Center,
            ) {
                Text(ChatListFormat.initials(name), style = MsgrTypography.initials, color = MsgrColors.accent)
            }
            Text(
                text = name,
                style = MsgrTypography.rowTitle,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A full-width sheet button at the house primary height (≥ the profile's 48dp floor); dimmed while disabled. */
// detekt LongParameterList: one button's label, two colours, test id, state and action.
@Suppress("LongParameterList")
@Composable
private fun SheetButton(
    label: String,
    container: Brush,
    content: Color,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = maxOf(MsgrDimens.nicknameButtonHeight, MsgrDimens.contactProfileRowMinHeight))
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            // MSGR-27.2-ANDROID: the fill grows 1dp while held (unclipped); a disabled button never grows.
            .pressFill(container, RoundedCornerShape(MsgrDimens.nicknameButtonCorner), enabled = enabled)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.bodyStrong, color = content)
    }
}
