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
import kotlinx.coroutines.flow.map

/**
 * The review's conversation mode (MSGR-31.21-ANDROID): the capture was taken from inside one chat, so there is no
 * "Send to" sheet — only [row], that conversation, and why it is not there yet. While [row] is null exactly one of
 * three things holds (MSGR-11.261-ANDROID): [loading] (msgr.db has not answered yet — still opening, or the first read
 * is pending), [gone] (msgr.db answered null for this id, so the chat was deleted — by the expiry job, a linked device
 * or anything else) or [failed] (msgr.db did not open; [onRetry] opens it again). It never reads contacts or the
 * Send to targets.
 */
class DirectSend(
    val row: ConversationRow?,
    val failed: Boolean = false,
    val gone: Boolean = false,
    val onRetry: () -> Unit = {},
) {
    /** No answer from msgr.db yet: no row, and neither a failed open nor a null answer. */
    val loading: Boolean get() = row == null && !failed && !gone
}

/** A finished read of the conversation's row, in which a null [row] means msgr.db answered "no such chat". */
internal class RowRead(val row: ConversationRow?)

/**
 * The one mapping from what msgr.db has said to the bar's state, kept pure so "still reading" and "the chat is gone"
 * are told apart on the signal itself: no [read] yet is loading, never gone. A failed open wins over a stale [read],
 * and a [read] only counts once msgr.db is [Opened.Ready] (a reopen cannot show an old answer).
 */
internal fun directSendOf(
    opened: Opened<*>,
    read: RowRead?,
    onRetry: () -> Unit,
): DirectSend {
    if (opened is Opened.Failed) return DirectSend(row = null, failed = true, onRetry = onRetry)
    val answer = read.takeIf { opened is Opened.Ready }
    return DirectSend(row = answer?.row, gone = answer != null && answer.row == null, onRetry = onRetry)
}

/**
 * The conversation [conversationId]'s row, read live from msgr.db ([DirectSend.loading] until read, [DirectSend.gone]
 * if it is gone). When msgr.db cannot be opened the result is [DirectSend.failed] (never "loading" for good); a new
 * [attempt] opens it again.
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
    val read by remember(dao, conversationId) { dao?.conversation(conversationId)?.map(::RowRead) ?: emptyFlow() }
        .collectAsState(initial = null)
    return directSendOf(opened, read, onRetry)
}

/**
 * The conversation mode's panel in place of the "Send to" sheet: the sheet's own geometry (theme background, 26dp top
 * corners, 14/16/30 padding) around just the Send button — the sheet's 50dp, radius 17, accent fade and onAccent ink.
 * It reads "Send" (never "Send to N"), "Sending…" with the progress ring while the send runs, and stays on the raised
 * fill, disabled, until [DirectSend.row] has resolved. A send that failed shows the sheet's error line above Send; an
 * unreadable msgr.db shows its failure line and a 44dp Try again; while the row is read it shows the sheet's loading
 * line, and a chat msgr.db no longer has says "This chat is no longer available" (MSGR-11.261-ANDROID) — Send is
 * disabled in all three. Not drawn on the artboard (see [CameraSendDimens]).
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
        when {
            direct.failed -> LoadFailedLine(direct.onRetry)
            direct.gone -> ChatGoneLine()
            direct.loading -> LoadingLine()
        }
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

/**
 * MSGR-11.261-ANDROID: msgr.db has not yet answered for this chat (still opening, or the first read is pending), so
 * Send's disabled grey is explained — the sheet's own loading line, under the same `SEND_LOADING` tag (the sheet is
 * never composed in conversation mode, so the tag names one node).
 */
@Composable
private fun LoadingLine() {
    Text(
        text = stringResource(R.string.camera_send_loading),
        style = CameraSendDimens.subtitleStyle,
        color = MsgrColors.muted,
        modifier = Modifier.padding(bottom = CameraSendDimens.rowPadding).testTag(CameraTags.SEND_LOADING),
    )
}

/**
 * MSGR-11.261-ANDROID: msgr.db answered null for this chat — it was deleted while the review was open (the expiry job,
 * a linked device, any deleter) — so Send, which can never become live, says why. Announced politely; no Try again,
 * as there is nothing to retry. Leaving the review on its own was considered and declined: it would drop the user's
 * capture without being asked, and Retake, Back and Discard are all still available.
 */
@Composable
private fun ChatGoneLine() {
    Text(
        text = stringResource(R.string.camera_send_direct_gone),
        style = CameraSendDimens.subtitleStyle,
        color = MsgrColors.warn,
        modifier =
        Modifier
            .padding(bottom = CameraSendDimens.rowPadding)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(CameraTags.SEND_CHAT_GONE),
    )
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
    val enabled = row != null && !state.sending && !state.held
    val shape = RoundedCornerShape(CameraSendDimens.sendRadius)
    val label =
        stringResource(
            when {
                state.sending -> R.string.camera_send_sending
                state.held -> R.string.camera_send_finding_faces
                else -> R.string.camera_send_direct
            },
        )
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
        if (state.sending || state.held) {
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
