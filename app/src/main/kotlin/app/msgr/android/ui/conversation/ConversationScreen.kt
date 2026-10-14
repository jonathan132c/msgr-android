package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.GroupComposerMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

/**
 * One conversation, as drawn on the Conversation artboard (MSGR-3.6-ANDROID): the header (back, initials, name with
 * the verified tick, the disappearing-message subtitle, and the call buttons — disabled until MSGR-8.2-ANDROID), the
 * pinned banner when there is one, the message list newest at the bottom, and the composer — or, while a verified
 * contact's safety number changed unaccepted, the accept gate (MSGR-2.6-ANDROID) — and, over all of it, the
 * view-once viewer while one is open (MSGR-5.4-ANDROID). Stateless: everything
 * it shows is [state] and [composer], every event goes to [actions]; [format] pins the times in tests.
 */
@Composable
fun ConversationScreen(
    state: ConversationUiState,
    composer: ComposerState,
    actions: ConversationActions,
    format: ConversationFormat,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier =
            Modifier
                .fillMaxSize()
                .background(MsgrColors.background)
                .imePadding()
                .testTag(ConversationTags.ROOT),
        ) {
            ConversationHeader(state, actions)
            state.pinned?.let { PinnedBannerRow(it) }
            MessageList(state, format, actions, Modifier.weight(1f))
            // MSGR-2.6-ANDROID: a verified contact's new key blocks sending until the user accepts it.
            // MSGR-6.2-ANDROID: a group's composer gives way to its reason when this account may not send.
            val group = state.group
            if (state.safetyNumberChanged) {
                SafetyNumberGate(state.title, actions)
            } else if (group != null && group.composer != GroupComposerMode.Open) {
                GroupComposerNotice(group.composer)
            } else {
                group?.let { MentionPicker(composer, it, actions) }
                Composer(composer, state, actions)
            }
        }
        // MSGR-5.4-ANDROID: the view-once viewer covers the whole screen, in this same window.
        state.viewOnceOpen?.let { ViewOnceViewer(it, state.images, actions) }
    }
}

@Composable
private fun ConversationHeader(
    state: ConversationUiState,
    actions: ConversationActions,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.conversationHeaderHeight)
            .padding(horizontal = MsgrDimens.conversationHeaderPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.conversationHeaderGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderButton(ConversationIcons.back, stringResource(R.string.conversation_back), true, actions::onBack)
        InitialsTile(state.title)
        // Tapping the name opens "Verify safety number" (MSGR-2.6-ANDROID); in a group, Group info (MSGR-6.2-ANDROID).
        val isGroup = state.group != null
        val openLabel = stringResource(if (isGroup) R.string.group_open_info else R.string.safety_number_open)
        val open = if (isGroup) actions::onOpenGroupInfo else actions::onOpenSafetyNumber
        TitleColumn(
            state,
            actions::onOpenTimer,
            Modifier
                .weight(1f)
                .clickable(onClickLabel = openLabel, role = Role.Button, onClick = open)
                .testTag(ConversationTags.OPEN_SAFETY_NUMBER),
        )
        // Calls arrive with MSGR-8.2-ANDROID; the buttons exist now so the header matches the artboard.
        HeaderButton(ConversationIcons.video, stringResource(R.string.conversation_video_call), false) {}
        HeaderButton(ConversationIcons.phone, stringResource(R.string.conversation_voice_call), false) {}
    }
}

/** The 40dp initials tile, accent on the artboard's dark olive. */
@Composable
private fun InitialsTile(title: String) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.conversationAvatarSize)
            .clip(RoundedCornerShape(MsgrDimens.conversationAvatarCorner))
            .background(MsgrColors.avatarTile),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = ChatListFormat.initials(title),
            style = MsgrTypography.initials,
            color = MsgrColors.accent,
        )
    }
}

/**
 * The name (a heading) with the verified tick when verified, over the timer subtitle — "Disappears after …", or
 * "Disappearing messages off" — which opens the Timer screen ([onOpenTimer], MSGR-5.2-ANDROID), as the artboard
 * links it.
 */
@Composable
private fun TitleColumn(
    state: ConversationUiState,
    onOpenTimer: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.conversationSubtitleGap),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.conversationTitleGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.title,
                style = MsgrTypography.conversationName,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            if (state.verified) {
                Icon(
                    imageVector = ConversationIcons.verified,
                    contentDescription = stringResource(R.string.conversation_verified),
                    tint = MsgrColors.accent,
                )
            }
        }
        val openTimer = stringResource(R.string.conversation_open_timer)
        Row(
            modifier =
            Modifier
                // A plain clickable gets no minimum interactive size, so the way into the timer is held at 44dp itself.
                // The 56dp header leaves the subtitle ~34dp under the name, which would clamp heightIn, so the target
                // measures unbounded and overhangs its slot, centred on the subtitle.
                .wrapContentHeight(unbounded = true)
                .heightIn(min = MinTouchTarget)
                .clickable(onClickLabel = openTimer, role = Role.Button, onClick = onOpenTimer)
                .testTag(ConversationTags.OPEN_TIMER),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.timerGlyphGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = ConversationIcons.timer, contentDescription = null, tint = MsgrColors.muted)
            Text(
                text =
                if (state.timerSeconds > 0) {
                    stringResource(
                        R.string.conversation_disappears_after,
                        ConversationFormat.timerLabel(state.timerSeconds),
                    )
                } else {
                    stringResource(R.string.conversation_disappearing_off)
                },
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
            )
        }
    }
}

@Composable
private fun HeaderButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.headerButtonSize)
            .clip(RoundedCornerShape(MsgrDimens.headerButtonCorner))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = description, tint = MsgrColors.text)
    }
}

/** "Pinned: <text>" ellipsized, then "N of M" — rendering only until pinning lands (MSGR-5.6-ANDROID). */
@Composable
private fun PinnedBannerRow(pinned: PinnedBanner) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.pinnedBannerMargin)
            .height(MsgrDimens.pinnedBannerHeight)
            .clip(RoundedCornerShape(MsgrDimens.pinnedBannerCorner))
            .background(MsgrColors.surface)
            .padding(horizontal = MsgrDimens.pinnedBannerPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.pinnedBannerGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = ConversationIcons.pin, contentDescription = null, tint = MsgrColors.accent)
        Text(
            text = stringResource(R.string.conversation_pinned, pinned.text),
            style = MsgrTypography.body,
            color = MsgrColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.conversation_pinned_position, pinned.position, pinned.count),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
        )
    }
}

/**
 * Newest at the bottom (a reversed list), the typing row below the newest message. When the oldest loaded message
 * scrolls into view it tells [actions] once per window, so the route can load an older page (MSGR-11.18-ANDROID).
 */
@Composable
private fun MessageList(
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
    modifier: Modifier,
) {
    val listState = rememberLazyListState()
    // The oldest loaded message is the last item of the reversed list. Matching its KEY (not just "last index is the
    // final one") keeps a not-yet-measured layout — empty, or only the typing row — from reading as "oldest reached"
    // the moment a page arrives, which would load a second page before the user has scrolled at all.
    val oldestId = state.messages.firstOrNull()?.id
    LaunchedEffect(listState, oldestId) {
        if (oldestId == null) return@LaunchedEffect
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == oldestId
        }.distinctUntilChanged()
            .filter { it }
            .first()
        actions.onReachedOldest()
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag(ConversationTags.LIST),
        state = listState,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.messageGap),
        contentPadding =
        PaddingValues(
            start = MsgrDimens.messageListPadding,
            top = MsgrDimens.messageListPadding,
            end = MsgrDimens.messageListPadding,
            bottom = MsgrDimens.messageListBottomPadding,
        ),
    ) {
        if (state.peerTyping) item(key = TYPING_KEY) { TypingRow(state.title) }
        items(state.messages.asReversed(), key = { it.id }) { message ->
            MessageItem(message, state, format, actions)
        }
    }
}

private const val TYPING_KEY = "typing"
