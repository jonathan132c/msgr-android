package app.msgr.android.ui.conversation

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatarFrame
import app.msgr.android.ui.theme.VerifiedBadge
import app.msgr.android.ui.theme.headerButtonPress
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.verifiedBadgeSizeFor
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.GroupComposerMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * One conversation, as drawn on the Conversation artboard (MSGR-3.6-ANDROID): the header (back, initials, name with
 * the verified badge, the disappearing-message subtitle, and the call buttons — disabled until MSGR-8.2-ANDROID), the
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
    // MSGR-29.1-ANDROID: the change-chat-background sheet a long press on the list's background opens.
    var backgroundOptions by rememberSaveable { mutableStateOf(false) }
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
            MessageList(state, format, actions, Modifier.weight(1f)) { backgroundOptions = true }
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
        if (backgroundOptions) {
            ChatBackgroundSheet(state.chatBackground != null, actions) { backgroundOptions = false }
        }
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
            AvatarTile(state.title, state.peerAvatar, state.peerAci)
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
        // MSGR-29.1-ANDROID: the three-dot overflow menu (Change / Remove chat background).
        ChatOverflowMenu(hasBackground = state.chatBackground != null, actions = actions)
    }
}

/**
 * The 40dp header tile: the peer's profile picture when one is decoded (MSGR-2.14-ANDROID), else their initials,
 * accent on the artboard's dark olive. The picture is decorative — the name beside it is the heading TalkBack reads.
 * [personAci] (MSGR-33.6-ANDROID) is the direct peer, whose screenshot warning dot the shared frame draws at the tile's
 * top-left; null for a group or Note to Self.
 */
@Composable
private fun AvatarTile(
    title: String,
    photo: ImageBitmap?,
    personAci: String?,
) {
    PersonAvatarFrame(
        personAci,
        MsgrDimens.conversationAvatarSize,
        ConversationTags.HEADER_SCREENSHOT_DOT,
        Modifier.testTag(ConversationTags.HEADER_AVATAR),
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
}

/**
 * The name (a heading) with the verified badge when verified, over the timer subtitle — "Disappears after …", or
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
                // MSGR-30.2-ANDROID: the shared badge, sized to the name's line height.
                VerifiedBadge(
                    size = verifiedBadgeSizeFor(MsgrTypography.conversationName),
                    contentDescription = stringResource(R.string.conversation_verified),
                    modifier = Modifier.testTag(ConversationTags.VERIFIED_BADGE),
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
                // One line in the 56dp header, however narrow the overflow button (MSGR-29.1-ANDROID) leaves it.
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun HeaderButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.headerButtonSize)
            // No clip before it: it would cut off the 1dp press growth (MSGR-27.2/MSGR-11.214-ANDROID).
            .headerButtonPress(interactions, enabled, onClick),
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
            // MSGR-27.18-ANDROID: a tappable card, so the neutral fade as its press surface (grown 1dp while held; no
            // clip before it, which would hide the growth).
            .pressFill(neutralFillBrush(), RoundedCornerShape(MsgrDimens.pinnedBannerCorner))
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
 * (MSGR-21.4-ANDROID). A row that arrives while the list scrolls to it plays its one-shot entrance
 * (MSGR-21.1-ANDROID, [rememberArrivals] / [messageEntrance]): it opens to its height while its bubble lifts out of
 * the composer or rises in from below — after the typing row fades out, when a peer's message replaces it.
 */
@Composable
private fun MessageList(
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
    modifier: Modifier,
    onBackgroundLongPress: () -> Unit,
) {
    val listState = LocalConversationListState.current ?: rememberLazyListState()
    // MSGR-3.10 / MSGR-21.4-ANDROID: what a new newest message does — scroll, or the pill's count; MSGR-21.1-ANDROID:
    // which rows enter, sampled from MessageMotion (opacity only with the system's animations removed).
    val motionEnabled = rememberMotionEnabled()
    val arrivals = rememberArrivals(state, listState, motionEnabled)
    var unread by arrivals.unread
    val probe = LocalMessageMotionProbe.current
    // The typing row, or its fade-out before a peer's bubble; held gone after that fade until the peer stops typing.
    val (typingShown, typingOut) = arrivals.entrances.typingRow(state.peerTyping)
    // Every row's animateItem() placement: row-grow's glide, held off while a new row's own height moves the rows.
    val placement = rowPlacement(motionEnabled, arrivals.entrances.growing)
    PinnedScroll(state, listState, typingShown)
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
    // MSGR-29.1-ANDROID: the chat background under the rows, and a long press on it that no bubble claimed.
    ChatBackgroundArea(state.chatBackground, onBackgroundLongPress, modifier.fillMaxWidth()) {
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
            if (typingShown) {
                item(key = TYPING_KEY) {
                    Box(
                        modifier =
                        Modifier
                            .animateItem(fadeInSpec = null, placementSpec = placement, fadeOutSpec = null)
                            .typingOut(typingOut, probe),
                    ) { TypingRow(state.title, motionEnabled) }
                }
            }
            messageRows(state, format, actions, MessageRowMotion(arrivals.entrances, placement, probe))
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

/** What [messageRows] needs to move its rows (MSGR-21.1-ANDROID): the running entrances and the item placement. */
private class MessageRowMotion(
    val entrances: MessageEntrances,
    val placement: FiniteAnimationSpec<IntOffset>?,
    val probe: MessageMotionProbe?,
)

/**
 * The messages of [MessageList], newest first (the reversed list's bottom). Each row is placed by `animateItem()`
 * ([MessageRowMotion.placement]) with no fade in or out: an entering row's opacity is its entrance's, and a removed
 * row leaves at once.
 */
private fun LazyListScope.messageRows(
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
    motion: MessageRowMotion,
) {
    items(state.messages.asReversed(), key = { it.id }) { message ->
        // Looked up, not remembered in the item: a recycled or re-entering row finds no finished entrance.
        val entrance = motion.entrances.of(message.id)
        Box(
            modifier =
            Modifier
                .animateItem(fadeInSpec = null, placementSpec = motion.placement, fadeOutSpec = null)
                .messageEntrance(message.id, entrance, motion.probe, LocalLayoutDirection.current),
        ) {
            CompositionLocalProvider(LocalMessageEntrance provides entrance) {
                MessageItem(message, state, format, actions)
            }
        }
    }
}

/**
 * MSGR-5.6-ANDROID: each pinned-banner tap names a message (and bumps a counter, so the same one scrolls again); the
 * list scrolls to it, one item further while the typing row ([typingShown]) sits below the newest message.
 */
@Composable
private fun PinnedScroll(
    state: ConversationUiState,
    listState: LazyListState,
    typingShown: Boolean,
) {
    LaunchedEffect(state.scrollTo) {
        val id = state.scrollTo?.first ?: return@LaunchedEffect
        val index = state.messages.asReversed().indexOfFirst { it.id == id }
        if (index >= 0) listState.animateScrollToItem(index + if (typingShown) 1 else 0)
    }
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
