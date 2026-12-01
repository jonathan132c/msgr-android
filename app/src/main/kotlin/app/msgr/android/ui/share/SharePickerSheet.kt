package app.msgr.android.ui.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow

/**
 * The conversations a share can go to (MSGR-28.3-ANDROID), in the chat list's order: every direct, group and Note to
 * Self chat except a blocked one or an unanswered message request, where sending is refused anyway.
 */
internal fun shareTargets(rows: List<ConversationRow>): List<ConversationRow> = rows.filter {
    !it.blocked && !it.request
}

/**
 * The share-sheet conversation picker (MSGR-28.3-ANDROID): a bottom sheet listing [targets] by title, each row at
 * least [MinTouchTarget] tall. A tap hands the conversation's id to [onPick]; Cancel, Back or the scrim call
 * [onDismiss]. Stateless: [targets] is null while msgr.db opens (a spinner) and, once its open [failed], the sheet
 * says so with a Try again row that calls [onRetry].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharePickerSheet(
    targets: List<ConversationRow>?,
    failed: Boolean,
    onRetry: () -> Unit,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MsgrColors.surface) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = MsgrDimens.screenHorizontalPadding)
                .testTag(ShareTags.PICKER),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
        ) {
            Text(
                text = stringResource(R.string.share_picker_title),
                style = MsgrTypography.title,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() },
            )
            if (targets == null) PickerLoad(failed, onRetry)
            if (targets != null && targets.isEmpty()) {
                Text(
                    text = stringResource(R.string.share_picker_empty),
                    style = MsgrTypography.body,
                    color = MsgrColors.muted,
                    modifier = Modifier.testTag(ShareTags.EMPTY),
                )
            }
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(targets.orEmpty(), key = { it.id }) { row ->
                    PickerRow(
                        label = ChatListFormat.displayTitle(row),
                        tag = ShareTags.row(row.id),
                        color = MsgrColors.text,
                        onClick = { onPick(row.id) },
                    )
                }
            }
            PickerRow(
                label = stringResource(R.string.share_picker_cancel),
                tag = ShareTags.CANCEL,
                color = MsgrColors.accent,
                onClick = onDismiss,
            )
        }
    }
}

/** The picker before its rows are read: a spinner while msgr.db opens, or after a [failed] open, Try again. */
@Composable
private fun ColumnScope.PickerLoad(
    failed: Boolean,
    onRetry: () -> Unit,
) {
    if (!failed) {
        CircularProgressIndicator(
            color = MsgrColors.accent,
            modifier = Modifier.align(Alignment.CenterHorizontally).testTag(ShareTags.LOADING),
        )
        return
    }
    Text(
        text = stringResource(R.string.share_picker_failed),
        style = MsgrTypography.body,
        color = MsgrColors.muted,
        modifier = Modifier.testTag(ShareTags.FAILED),
    )
    PickerRow(
        label = stringResource(R.string.share_picker_retry),
        tag = ShareTags.RETRY,
        color = MsgrColors.accent,
        onClick = onRetry,
    )
}

/** One tappable line of the picker, 44dp+ tall. */
@Composable
private fun PickerRow(
    label: String,
    tag: String,
    color: Color,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style = MsgrTypography.bodyStrong,
        color = color,
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically)
            .testTag(tag),
    )
}
