package app.msgr.android.ui.conversation

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import kotlinx.coroutines.launch

/**
 * One conversation, as drawn on the Conversation artboard (MSGR-3.6-ANDROID): the header (back, initials, name with
 * the verified tick, the disappearing-message subtitle, and the call buttons — disabled until MSGR-8.2-ANDROID), the
 * pinned banner when there is one, the message list newest at the bottom, and the composer — or, while a verified
 * contact's safety number changed unaccepted, the accept gate (MSGR-2.6-ANDROID) — and, over all of it, the
 * view-once viewer while one is open (MSGR-5.4-ANDROID) or a normal photo's zoomable viewer (MSGR-5.8-ANDROID).
 * MSGR-5.6-ANDROID: a message request shows its messages above Accept / Block / Report and NO composer, a blocked chat
 * shows only a line saying so, the pinned banner cycles and scrolls on tap, and a long-pressed bubble's menu covers the
 * screen. Stateless: everything it shows is [state] and [composer], every event goes to [actions]; [format] pins the
 * times in tests.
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
            state.pinned?.let { PinnedBannerRow(it, actions) }
            MessageList(state, format, actions, Modifier.weight(1f))
            state.notice?.let { Notice(it) }
            val group = state.group
            when {
                // MSGR-5.6-ANDROID: a request has no composer until Accept; a blocked chat has none at all.
                state.requestState is RequestState.Blocked ->
                    BlockedBar(state.title, (state.requestState as RequestState.Blocked).reported)
                state.requestState == RequestState.Request -> RequestBar(state.title, actions)
                // MSGR-2.6-ANDROID: a verified contact's new key blocks sending until the user accepts it.
                state.safetyNumberChanged -> SafetyNumberGate(state.title, actions)
                // MSGR-6.2-ANDROID: a group's composer gives way to its reason when this account may not send.
                group != null && group.composer != GroupComposerMode.Open -> GroupComposerNotice(group.composer)
                else -> {
                    group?.let { MentionPicker(composer, it, actions) }
                    Composer(composer, state, actions)
                }
            }
        }
        // MSGR-5.6-ANDROID: the long-press menu over everything but the viewers.
        state.menu?.let { MessageMenu(it, actions) }
        // MSGR-5.8-ANDROID: a normal photo's zoomable viewer, in this same window, so the list keeps its place.
        state.imageOpen?.let { ImageViewer(it, actions) }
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
        // Tapping the avatar and name block opens the contact profile (MSGR-18.1-ANDROID; Verify safety number moved
        // into it); in a group, Group info (MSGR-6.2-ANDROID).
        val isGroup = state.group != null
        val openLabel = stringResource(if (isGroup) R.string.group_open_info else R.string.conversation_open_contact)
        val open = if (isGroup) actions::onOpenGroupInfo else actions::onOpenContactProfile
        Row(
            modifier =
            Modifier
                .weight(1f)
                .clickable(onClickLabel = openLabel, role = Role.Button, onClick = open)
                .testTag(ConversationTags.OPEN_PROFILE),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.conversationHeaderGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarTile(state.title, state.peerAvatar)
            TitleColumn(state, actions::onOpenTimer, Modifier.weight(1f))
        }
        // MSGR-8.2-ANDROID: each starts a 1:1 call (video or voice) through the call screen.
        val calls = state.callsEnabled
        HeaderButton(ConversationIcons.video, stringResource(R.string.conversation_video_call), calls) {
            actions.onStartCall(video = true)
        }
        HeaderButton(ConversationIcons.phone, stringResource(R.string.conversation_voice_call), calls) {
            actions.onStartCall(video = false)
        }
    }
}

/**
 * The 40dp header tile: the peer's profile picture when one is decoded (MSGR-2.14-ANDROID), else their initials,
 * accent on the artboard's dark olive. The picture is decorative — the name beside it is the heading TalkBack reads.
 */
@Composable
private fun AvatarTile(
    title: String,
    photo: ImageBitmap?,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.conversationAvatarSize)
            .clip(RoundedCornerShape(MsgrDimens.conversationAvatarCorner))
            .background(MsgrColors.avatarTile),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().testTag(ConversationTags.HEADER_AVATAR_PHOTO),
            )
        } else {
            Text(
                text = ChatListFormat.initials(title),
                style = MsgrTypography.initials,
                color = MsgrColors.accent,
                modifier = Modifier.testTag(ConversationTags.HEADER_AVATAR_INITIALS),
            )
        }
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

/**
 * "Pinned: <text>" ellipsized, then "N of M" (MSGR-5.6-ANDROID); a tap shows the next pin and scrolls to its message.
 */
@Composable
private fun PinnedBannerRow(
    pinned: PinnedBanner,
    actions: ConversationActions,
) {
    val next = stringResource(R.string.conversation_pinned_open)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.pinnedBannerMargin)
            .height(MsgrDimens.pinnedBannerHeight)
            .clip(RoundedCornerShape(MsgrDimens.pinnedBannerCorner))
            .background(MsgrColors.surface)
            .clickable(onClickLabel = next, role = Role.Button, onClick = actions::onPinnedBannerTap)
            .testTag(ConversationTags.PINNED_BANNER)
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
 * A new newest message the user sent scrolls back to the bottom (MSGR-3.10-ANDROID); a received one does only when
 * the list is already there, and otherwise the [NewMessagesPill] counts it until a tap or a scroll reaches the bottom
 * (MSGR-21.4-ANDROID).
 */
@Composable
private fun MessageList(
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
    modifier: Modifier,
) {
    val listState = LocalConversationListState.current ?: rememberLazyListState()
    // MSGR-5.6-ANDROID: each banner tap names a message (and bumps a counter, so the same one scrolls again).
    LaunchedEffect(state.scrollTo) {
        val id = state.scrollTo?.first ?: return@LaunchedEffect
        val index = state.messages.asReversed().indexOfFirst { it.id == id }
        if (index >= 0) listState.animateScrollToItem(index + if (state.peerTyping) 1 else 0)
    }
    // MSGR-3.10 / MSGR-21.4-ANDROID: what a new newest message does — scroll, or the pill's count.
    var unread by rememberUnreadArrivals(state, listState)
    val scope = rememberCoroutineScope()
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
    Box(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(ConversationTags.LIST),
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
        // Over the list's bottom edge, centred, just above whatever sits under the list (the composer).
        if (unread > 0) {
            NewMessagesPill(
                count = unread,
                onClick = {
                    unread = 0
                    scope.launch { listState.animateScrollToItem(0) }
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = MsgrDimens.newMessagesPillBottom),
            )
        }
    }
}

/**
 * The newest-arrival effects of [MessageList], returning the "New messages" pill's count (0 = no pill).
 *
 * MSGR-3.10-ANDROID: a message SENT in this conversation scrolls the list to the bottom, even from far up, so the
 * newest bubble is fully visible (item 0 of the reversed list is the bottom-most: the typing row when shown, with the
 * newest message directly above it). Only a newest message that was NOT in the previous emission counts
 * (NewestArrival): an older page arriving, a status/receipt change, the newest row expiring, or the list re-entering
 * composition (back from the timer screen, a rotation — the restored position must survive) does not move the user.
 * The scroll is keyed on the arrived ID, so a later re-emission (a status change on the message just sent) does not
 * cancel the animation in flight.
 *
 * MSGR-21.4-ANDROID: a RECEIVED message scrolls only when the list is already at the bottom; scrolled away, the list
 * stays put (stable keys keep the first visible row anchored) and the count grows. Reaching the bottom by scrolling
 * resets it; so does a scroll to the newest row, and the pill's own tap (the caller sets it to 0). The count is not
 * saved, so re-entering composition never shows a pill.
 */
@Composable
private fun rememberUnreadArrivals(
    state: ConversationUiState,
    listState: LazyListState,
): MutableIntState {
    val arrival = remember { NewestArrival() }
    var arrivedId by remember { mutableStateOf<String?>(null) }
    val unread = remember { mutableIntStateOf(0) }
    // Read in composition, so it is the layout from BEFORE these messages were placed (the effect below may start
    // after the new row is laid out and re-anchored); without read observation, so scrolling does not recompose here.
    val atBottom =
        Snapshot.withoutReadObservation {
            NewMessages.isAtBottom(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
    LaunchedEffect(state.messages) {
        val id = arrival.observe(state.messages.map { it.id }) ?: return@LaunchedEffect
        val arrived = NewMessages.arrivedRows(state.messages, arrival.previousNewest)
        when (val outcome = NewMessages.outcome(arrived, state.selfAci, atBottom, unread.intValue)) {
            ArrivalOutcome.ScrollToNewest -> {
                unread.intValue = 0
                arrivedId = id
            }
            is ArrivalOutcome.ShowPill -> unread.intValue = outcome.count
        }
    }
    LaunchedEffect(arrivedId) {
        if (arrivedId != null) listState.animateScrollToItem(0)
    }
    // Reaching the bottom by scrolling hides the pill (MSGR-21.4-ANDROID).
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
            .distinctUntilChanged()
            .filter { it }
            .collect { unread.intValue = 0 }
    }
    return unread
}

/** A one-line notice above the composer (a block or report that could not reach the server). */
@Composable
private fun Notice(text: String) {
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = MsgrColors.warn,
        modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.composerHorizontalPadding),
    )
}

private const val TYPING_KEY = "typing"

/**
 * Test-only seam: the message list's [LazyListState], null (the default) = the list remembers its own. Lets
 * ConversationNewestArrivalTest read the list's first visible item directly (MSGR-21.4-ANDROID AC1), as
 * LocalAddMembersListState does for the add-members tabs; production never provides it.
 */
internal val LocalConversationListState = staticCompositionLocalOf<LazyListState?> { null }
