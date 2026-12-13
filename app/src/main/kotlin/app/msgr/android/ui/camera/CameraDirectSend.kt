// detekt MatchingDeclarationName: the file is the conversation mode's whole review half (the [DirectSend] holder, its
// msgr.db read and the Send bar), named for the feature, as the plan's file list names it.
@file:Suppress("MatchingDeclarationName")

package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.db.ConversationDao
import app.msgr.android.ui.chatlist.openConversationDao
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The review's conversation mode (MSGR-31.21-ANDROID): the capture was taken from inside one chat, so there is no
 * "Send to" sheet — only [row], that conversation (null while it is read), and whether reading msgr.db [failed]
 * ([onRetry] opens it again). It never reads contacts or the Send to targets.
 */
class DirectSend(
    val row: ConversationRow?,
    val failed: Boolean = false,
    val onRetry: () -> Unit = {},
)

/**
 * The conversation [conversationId]'s row, read live from msgr.db (null until read, or if it is gone). When msgr.db
 * cannot be opened the result is [DirectSend.failed] (never "loading" for good); a new [attempt] opens it again.
 */
@Composable
internal fun rememberDirectChat(
    conversationId: String,
    attempt: Int,
    onRetry: () -> Unit,
): DirectSend {
    val context = LocalContext.current.applicationContext
    val opened by produceState<Opened<ConversationDao>>(Opened.Loading, context, attempt) {
        value = Opened.Loading
        value = openConversationDao(context, "camera_send_db_open_failed")?.let { Opened.Ready(it) } ?: Opened.Failed
    }
    val dao = (opened as? Opened.Ready)?.value
    val row by remember(dao, conversationId) { dao?.conversation(conversationId) ?: emptyFlow() }
        .collectAsState(initial = null)
    return DirectSend(row = row, failed = opened == Opened.Failed, onRetry = onRetry)
}

/**
 * The conversation mode's panel in place of the "Send to" sheet: the sheet's own geometry (theme background, 26dp top
 * corners, 14/16/30 padding) around just the Send button — the sheet's 50dp, radius 17, accent fade and onAccent ink.
 * It reads "Send" (never "Send to N"), "Sending…" with the progress ring while the send runs, and stays on the raised
 * fill, disabled, until [DirectSend.row] has resolved. A send that failed shows the sheet's error line above Send; an
 * unreadable msgr.db shows its failure line and a 44dp Try again. Not drawn on the artboard (see [CameraSendDimens]).
 */
@Composable
internal fun CameraDirectSendBar(
    state: CameraSendState,
    direct: DirectSend,
    onSend: (ConversationRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(topStart = CameraSendDimens.sheetRadius, topEnd = CameraSendDimens.sheetRadius)
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            // Tagged before its padding, so the node's bounds are the whole panel.
            .testTag(CameraTags.DIRECT_SEND_BAR)
            .background(MsgrColors.background, shape)
            .padding(
                start = CameraSendDimens.sheetSide,
                top = CameraSendDimens.sheetTop,
                end = CameraSendDimens.sheetSide,
                bottom = CameraSendDimens.sheetBottom,
            ),
    ) {
        if (direct.failed) LoadFailedLine(direct.onRetry)
        val problem = state.problem
        if (problem != null) {
            val tooLarge = problem == CameraSendProblem.TooLarge
            val message = if (tooLarge) R.string.camera_send_too_large else R.string.camera_send_failed
            Text(
                text = stringResource(message),
                style = CameraSendDimens.noteStyle,
                color = MsgrColors.warn,
                modifier =
                Modifier
                    .padding(bottom = CameraSendDimens.searchGap)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(CameraTags.SEND_ERROR),
            )
        }
        DirectSendButton(state, direct.row, onSend)
    }
}

/** msgr.db did not open: "Could not load your chats" (announced) and a 44dp Try again, as on the sheet. */
@Composable
private fun LoadFailedLine(onRetry: () -> Unit) {
    Column(modifier = Modifier.padding(bottom = CameraSendDimens.rowPadding)) {
        Text(
            text = stringResource(R.string.camera_send_load_failed),
            style = CameraSendDimens.subtitleStyle,
            color = MsgrColors.warn,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(CameraTags.SEND_LOAD_FAILED),
        )
        Text(
            text = stringResource(R.string.camera_send_load_retry),
            style = CameraSendDimens.subtitleStyle,
            color = MsgrColors.accent,
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .clickable(role = Role.Button, onClick = onRetry)
                .wrapContentHeight(Alignment.CenterVertically)
                .testTag(CameraTags.SEND_LOAD_RETRY),
        )
    }
}

/** `height:50px;border-radius:17px;font:600 16px`, as the sheet's Send, under the same `SEND_BUTTON` tag. */
@Composable
private fun DirectSendButton(
    state: CameraSendState,
    row: ConversationRow?,
    onSend: (ConversationRow) -> Unit,
) {
    val enabled = row != null && !state.sending
    val shape = RoundedCornerShape(CameraSendDimens.sendRadius)
    val label = stringResource(if (state.sending) R.string.camera_send_sending else R.string.camera_send_direct)
    // The raised fill with muted ink until the conversation resolved; the accent fade from then on (also sending).
    val filled = row != null
    val ink = if (filled) MsgrColors.onAccent else MsgrColors.muted
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = CameraSendDimens.sendHeight)
            .then(
                if (filled) {
                    Modifier.accentFill(accentFillBrush(), shape)
                } else {
                    Modifier.background(MsgrColors.raised, shape)
                },
            ).clickable(enabled = enabled, role = Role.Button) { row?.let(onSend) }
            .testTag(CameraTags.SEND_BUTTON),
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.sendGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = CameraSendDimens.sendStyle, color = ink)
        if (state.sending) {
            CircularProgressIndicator(
                modifier = Modifier.size(CameraSendDimens.progress).testTag(CameraTags.SEND_PROGRESS),
                color = ink,
                strokeWidth = CameraSendDimens.progressStroke,
            )
        } else {
            Icon(CameraSendIcons.arrow, contentDescription = null, tint = ink)
        }
    }
}
