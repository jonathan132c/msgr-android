package app.msgr.android.ui.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

// Chips are drawn 36dp tall but laid out at the 44dp touch floor; the row's padding gives back the difference so the
// visible spacing matches the canvas (14dp above, 10dp below).
private val chipTouchSlack: Dp = (MinTouchTarget - MsgrDimens.chipHeight) / 2
internal val ChipRowTopPadding: Dp = MsgrDimens.sectionTopPadding - chipTouchSlack
internal val ChipRowBottomPadding: Dp = MsgrDimens.chipRowBottomPadding - chipTouchSlack

/** One folder chip: accent-filled when selected, outlined otherwise. */
@Composable
internal fun FolderChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(MsgrDimens.chipCorner)
    val look =
        if (selected) {
            Modifier.background(MsgrColors.accent)
        } else {
            Modifier.border(MsgrDimens.chipBorder, MsgrColors.border, shape)
        }
    Box(
        modifier =
        Modifier
            .minimumInteractiveComponentSize()
            .height(MsgrDimens.chipHeight)
            .clip(shape)
            .then(look)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = MsgrDimens.chipHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (selected) MsgrTypography.bodyStrong else MsgrTypography.body,
            color = if (selected) MsgrColors.onAccent else MsgrColors.text,
        )
    }
}

/**
 * The dashed round "Edit folders" button at the end of the chip row (MSGR-3.14-ANDROID: it replaced 3.5's "New
 * folder" plus and opens the Chat folders screen). The 36dp dashed circle is drawn inside a 44dp clickable node, so
 * the node a test or TalkBack finds measures the touch floor itself, not just its touch slop.
 */
@Composable
internal fun EditFoldersButton(onClick: () -> Unit) {
    Box(
        modifier =
        Modifier
            .size(MinTouchTarget)
            .clip(RoundedCornerShape(MsgrDimens.chipCorner))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.chipHeight)
                .drawBehind {
                    val width = MsgrDimens.chipBorder.toPx()
                    val dash = MsgrDimens.newFolderDash.toPx()
                    drawRoundRect(
                        color = MsgrColors.border,
                        cornerRadius = CornerRadius(MsgrDimens.chipCorner.toPx()),
                        style = Stroke(width = width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ChatListIcons.editFolders,
                contentDescription = stringResource(R.string.chat_list_edit_folders),
                tint = MsgrColors.muted,
            )
        }
    }
}
