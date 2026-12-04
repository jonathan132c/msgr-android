package app.msgr.android.ui.calls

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.backups.SecondaryButton
import app.msgr.android.ui.conversation.ConversationIcons
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.headerButtonPress
import app.msgr.core.calls.CallHistory
import app.msgr.core.calls.CallHistoryItem
import app.msgr.core.calls.CallOutcome
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ChatTimeFormatter

/**
 * The Calls tab's body (MSGR-8.7-ANDROID), stateless: the history newest first — peer, outcome, time, and the duration
 * of a call that connected — each row opening its conversation, with voice and video callback buttons that follow the
 * call policy (disabled for a blocked contact or a message request). [items] is null while msgr.db is still being
 * read (nothing is drawn, so the empty state never flashes before history), and empty for the empty state. [failed]
 * (MSGR-11.45-ANDROID) means msgr.db could not be opened: "Could not load your calls" and a "Try again" that goes to
 * [CallsActions.onRetry], told apart from both the blank loading state and the empty state.
 */
@Composable
fun CallsScreen(
    items: List<CallHistoryItem>?,
    formatter: ChatTimeFormatter,
    actions: CallsActions,
    modifier: Modifier = Modifier,
    failed: Boolean = false,
) {
    when {
        failed -> LoadFailed(onRetry = actions::onRetry, modifier = modifier)
        items == null -> Box(modifier)
        items.isEmpty() -> EmptyCalls(modifier)
        else ->
            LazyColumn(modifier = modifier.testTag(CallsTags.LIST)) {
                items(items, key = { it.id }) { item -> CallHistoryRow(item, formatter, actions) }
            }
    }
}

@Composable
private fun EmptyCalls(modifier: Modifier) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(CallsTags.EMPTY)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.emptyStateTopPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowLineGap),
    ) {
        Text(text = stringResource(R.string.calls_empty), style = MsgrTypography.rowTitle, color = MsgrColors.text)
        Text(text = stringResource(R.string.calls_empty_hint), style = MsgrTypography.body, color = MsgrColors.muted)
    }
}

/** msgr.db could not be opened (MSGR-11.45-ANDROID): why, announced, and a full-width "Try again" (48dp tall). */
@Composable
private fun LoadFailed(
    onRetry: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(CallsTags.ERROR)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.emptyStateTopPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Text(
            text = stringResource(R.string.calls_load_failed),
            style = MsgrTypography.body,
            color = MsgrColors.warn,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        SecondaryButton(
            label = stringResource(R.string.calls_retry),
            onClick = onRetry,
            modifier = Modifier.fillMaxWidth().testTag(CallsTags.RETRY),
        )
    }
}

/** One call: direction-and-medium icon, peer name over the outcome line, the time, then the two callback buttons. */
@Composable
private fun CallHistoryRow(
    item: CallHistoryItem,
    formatter: ChatTimeFormatter,
    actions: CallsActions,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.chatRowHeight)
            .testTag(CallsTags.row(item.id))
            .padding(end = MsgrDimens.conversationHeaderPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.headerButtonGap),
    ) {
        RowBody(item, formatter, actions, Modifier.weight(1f))
        val voice = stringResource(R.string.calls_call_back_voice, item.title)
        CallBackButton(ConversationIcons.phone, voice, item.canCall, CallsTags.voice(item.id)) {
            actions.onCall(item, video = false)
        }
        val video = stringResource(R.string.calls_call_back_video, item.title)
        CallBackButton(ConversationIcons.video, video, item.canCall, CallsTags.video(item.id)) {
            actions.onCall(item, video = true)
        }
    }
}

@Composable
private fun RowBody(
    item: CallHistoryItem,
    formatter: ChatTimeFormatter,
    actions: CallsActions,
    modifier: Modifier,
) {
    Row(
        modifier =
        modifier
            .heightIn(min = MsgrDimens.chatRowHeight)
            .testTag(CallsTags.open(item.id))
            .clickable(role = Role.Button) { actions.onOpen(item) }
            .padding(start = MsgrDimens.screenHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowGap),
    ) {
        val direction = if (item.outgoing) R.string.calls_outgoing else R.string.calls_incoming
        Icon(
            imageVector = if (item.video) ConversationIcons.video else ConversationIcons.phone,
            contentDescription = stringResource(direction),
            // The conversation's call row draws a missed call in the warn color too.
            tint = if (item.outcome == CallOutcome.Missed) MsgrColors.warn else MsgrColors.muted,
        )
        TitleAndOutcome(item, Modifier.weight(1f))
        Text(
            text = formatter.format(item.at),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            modifier = Modifier.testTag(CallsTags.time(item.id)),
        )
    }
}

/** The peer's name over the outcome line, with the duration of a call that connected. */
@Composable
private fun TitleAndOutcome(
    item: CallHistoryItem,
    modifier: Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowLineGap),
    ) {
        Text(
            text = item.title,
            style = MsgrTypography.rowTitle,
            color = MsgrColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(CallsTags.title(item.id)),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.rowValueGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = CallHistory.label(item),
                style = MsgrTypography.body,
                color = if (item.outcome == CallOutcome.Missed) MsgrColors.warn else MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).testTag(CallsTags.label(item.id)),
            )
            item.durationMs?.let { duration ->
                Text(
                    text = ChatListFormat.duration(duration),
                    style = MsgrTypography.body,
                    color = MsgrColors.muted,
                    modifier = Modifier.testTag(CallsTags.duration(item.id)),
                )
            }
        }
    }
}

/** A 44dp callback button, like the conversation header's; dimmed and inert when the call policy refuses the peer. */
@Composable
private fun CallBackButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.headerButtonSize)
            // No clip before it: it would cut off the 1dp press growth (MSGR-27.2/MSGR-11.214-ANDROID).
            .headerButtonPress(interactions, enabled, onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = MsgrColors.text,
            modifier = Modifier.alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA),
        )
    }
}
