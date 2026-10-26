package app.msgr.android.ui.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/**
 * A folder delete's undo bar, shared by the Folders screen (MSGR-3.14-ANDROID) and the chat list's folder menu
 * (MSGR-3.15-ANDROID), so the two cannot drift apart: [text] with Undo, a polite live region like the artboard's
 * role=status bar. The caller's [modifier] comes first, so it sets the bar's height rule and anything drawn outside its
 * clip (the chat list's shadow); [maxLines] bounds the text.
 */
@Composable
internal fun FolderUndoBar(
    text: String,
    tag: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MsgrDimens.undoBarCorner))
            .background(MsgrColors.surface2)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(tag)
            .padding(start = MsgrDimens.undoBarStartPadding, end = MsgrDimens.undoBarEndPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.undoBarGap),
    ) {
        Text(
            text = text,
            style = MsgrTypography.body,
            color = MsgrColors.text,
            modifier = Modifier.weight(1f),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .widthIn(min = MinTouchTarget)
                .clickable(role = Role.Button, onClick = onUndo)
                .padding(horizontal = MsgrDimens.undoButtonPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.folders_undo),
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.accent,
            )
        }
    }
}
