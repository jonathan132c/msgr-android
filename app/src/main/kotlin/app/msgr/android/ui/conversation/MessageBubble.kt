package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.lerp
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.messageSendFromCorner
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.recvFillBrush
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.AddMembersRules
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlin.math.roundToInt

/** Bubble corners: the small "tail" corner sits top-start for incoming and top-end for outgoing (the artboard). */
internal val incomingShape =
    RoundedCornerShape(
        topStart = MsgrDimens.bubbleTailCorner,
        topEnd = MsgrDimens.bubbleCorner,
        bottomEnd = MsgrDimens.bubbleCorner,
        bottomStart = MsgrDimens.bubbleCorner,
    )
internal val outgoingShape =
    RoundedCornerShape(
        topStart = MsgrDimens.bubbleCorner,
        topEnd = MsgrDimens.bubbleTailCorner,
        bottomEnd = MsgrDimens.bubbleCorner,
        bottomStart = MsgrDimens.bubbleCorner,
    )

/**
 * One row of the message list, by kind: timer change, text bubble (with its link-preview card, MSGR-5.12-ANDROID:
 * [PreviewCard]), one or two emoji drawn large without a bubble (MSGR-5.21-ANDROID: [EmojiBubble]), unsupported, or —
 * MSGR-5.4-ANDROID — a voice note
 * ([VoiceBubble]), a view-once photo ([ViewOnceRow]) or photos and files ([AttachmentBubble]). Only dispatches.
 *
 * Every bubble opens its long-press menu (MSGR-5.6-ANDROID: reactions, Reply, Edit, Pin, Copy — also offered to
 * accessibility services as "Message options"), and its reactions sit under it as chips.
 *
 * Only a Text row can be replied to (swipe or the accessibility "Reply" action, MSGR-11.18-ANDROID): a quote carries
 * the quoted message's body, and an Unsupported row has none, a voice note's is its duration in ms and a view-once or
 * attachment row has no text of its own — so replying to them would send the peer an empty or meaningless quote.
 *
 * A row entering (MSGR-21.1-ANDROID) is given its running entrance as [LocalMessageEntrance]: a sent text bubble then
 * starts in the composer field's look and becomes the accent bubble as it settles.
 */
@Composable
internal fun MessageItem(
    message: MessageRow,
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
) {
    val outgoing = message.senderAci == state.selfAci
    if (message.kind == MessageKind.TimerUpdate) {
        TimerRow(message, outgoing, state.title)
        return
    }
    if (message.kind in BUBBLELESS_KINDS) {
        // System rows without a bubble: the safety-number notice (MSGR-2.6), a call row (MSGR-8.2-ANDROID) and
        // "You added …" (MSGR-6.4-ANDROID).
        when (message.kind) {
            MessageKind.Call -> CallRow(message)
            MessageKind.MembersAdded -> MembersAddedRow(message)
            MessageKind.StoryReaction -> StoryReactionRow(message, state)
            // MSGR-33.9-ANDROID: "You required screenshot blocking" / "<Name> requires …" / the group's sentence.
            MessageKind.ScreenshotPolicy, MessageKind.GroupScreenshotPolicy ->
                ScreenshotPolicyRow(message, outgoing, state.title)
            else -> SafetyNumberNotice(message, state.title)
        }
        return
    }
    val options = stringResource(R.string.conversation_message_options)
    // Keyed on the message alone, reading the latest actions (as HoldToRecord does): the route rebuilds its actions
    // object on every recomposition, and a pointerInput keyed on it would restart mid-press.
    val current by rememberUpdatedState(actions)
    val presses = LocalBubblePresses.current
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(ConversationTags.message(message.id))
            .semantics {
                customActions =
                    listOf(
                        CustomAccessibilityAction(options) {
                            current.onMessageMenu(message)
                            true
                        },
                    )
            },
        horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start,
    ) {
        // MSGR-29.1-ANDROID: the long-press sits on the bubble and its chips, not the full-width row, so the empty
        // space beside a bubble is the chat background's and its long-press offers the background option.
        Column(
            modifier =
            Modifier
                .testTag(ConversationTags.bubble(message.id))
                // Seen before a link or the retry tap inside the bubble can take the press (MSGR-5.10-ANDROID), and
                // claimed, so the list's background long-press leaves this press to the bubble.
                .pointerInput(message.id, presses) {
                    detectBubbleLongPress(presses) { current.onMessageMenu(message) }
                },
            horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start,
        ) {
            if (message.kind == MessageKind.Text) {
                SwipeToReply(message, actions) { MessageContent(message, outgoing, state, format, actions) }
            } else {
                MessageContent(message, outgoing, state, format, actions)
            }
            ReactionChips(message.id, state.reactions[message.id].orEmpty(), outgoing)
        }
    }
}

/** The system rows drawn without a bubble, a long-press menu or reactions (MSGR-23.5-ANDROID: story reactions too). */
private val BUBBLELESS_KINDS =
    setOf(
        MessageKind.SafetyNumberChange,
        MessageKind.Call,
        MessageKind.MembersAdded,
        MessageKind.StoryReaction,
        MessageKind.ScreenshotPolicy,
        MessageKind.GroupScreenshotPolicy,
    )

/** The bubble a non-timer row renders as, with or without the swipe-to-reply wrapper. */
@Composable
private fun MessageContent(
    message: MessageRow,
    outgoing: Boolean,
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
) {
    when (message.kind) {
        MessageKind.Voice -> VoiceBubble(message, outgoing, state.voice, actions)
        MessageKind.ViewOnce -> ViewOnceRow(message, outgoing, actions)
        MessageKind.Attachment -> AttachmentBubble(message, outgoing, state, format, actions)
        // MSGR-5.21-ANDROID: one or two emoji alone render large without a bubble.
        else ->
            if (showsLargeEmoji(message)) {
                EmojiBubble(message, outgoing, format, actions)
            } else {
                TextBubble(message, outgoing, state, format, actions)
            }
    }
}

/** The running entrance of the row being composed (MSGR-21.1-ANDROID), null when it is not entering. */
internal val LocalMessageEntrance = compositionLocalOf<EntranceClock?> { null }

/**
 * How far a sent text bubble entering (MSGR-21.1-ANDROID) has gone from the composer field's look to its own:
 * (fill and ink, corners), both 1 once settled, with no entrance, or under reduced motion (which fades only).
 */
private fun sendLook(entrance: EntranceClock?): Pair<Float, Float> {
    val sending = entrance?.takeIf { it.kind == EntranceKind.Send && !it.reduced }
    if (sending == null || sending.done) return 1f to 1f
    // Read in composition: the colors and shape feed the bubble's own modifiers; only this bubble recomposes, and
    // only until its entrance ends.
    val frame = sending.frame()
    return frame.fill to frame.shape
}

/** The outgoing bubble's shape [progress] of the way from the composer field's corners to its own. */
private fun sendShape(progress: Float): RoundedCornerShape {
    if (progress >= 1f) return outgoingShape
    val from = MsgrDimens.messageSendFromCorner
    return RoundedCornerShape(
        topStart = lerp(from, MsgrDimens.bubbleCorner, progress),
        topEnd = lerp(from, MsgrDimens.bubbleTailCorner, progress),
        bottomEnd = lerp(from, MsgrDimens.bubbleCorner, progress),
        bottomStart = lerp(from, MsgrDimens.bubbleCorner, progress),
    )
}

/** "You set disappearing messages to 1 week": centred, muted, with the timer glyph. */
@Composable
private fun TimerRow(
    message: MessageRow,
    outgoing: Boolean,
    peerTitle: String,
) {
    // :core says who changed the timer and to what (MSGR-5.2-ANDROID); the sentence is a string resource here, so it
    // can be translated (MSGR-11.26-ANDROID).
    val seconds = message.body?.toIntOrNull() ?: 0
    val change =
        ConversationFormat.timerChange(seconds, if (outgoing) null else ConversationFormat.firstName(peerTitle))
    val name = change.byName
    val timer = change.timer
    val text =
        when {
            timer == null && name == null -> stringResource(R.string.conversation_timer_off_by_you)
            timer == null -> stringResource(R.string.conversation_timer_off_by_peer, name.orEmpty())
            name == null -> stringResource(R.string.conversation_timer_set_by_you, timer)
            else -> stringResource(R.string.conversation_timer_set_by_peer, name, timer)
        }
    Row(
        modifier = Modifier.fillMaxWidth().testTag(ConversationTags.message(message.id)),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.systemRowGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = ConversationIcons.timer, contentDescription = null, tint = MsgrColors.muted)
        Text(text = text, style = MsgrTypography.caption, color = MsgrColors.muted)
    }
}

/** "Your safety number with <name> has changed" (MSGR-2.6-ANDROID): centred and muted, like the timer row. */
@Composable
private fun SafetyNumberNotice(
    message: MessageRow,
    peerTitle: String,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(ConversationTags.message(message.id)),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.systemRowGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = ConversationIcons.safetyNumber, contentDescription = null, tint = MsgrColors.muted)
        Text(
            text = stringResource(R.string.safety_number_changed_notice, peerTitle),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            modifier = Modifier.testTag(ConversationTags.safetyNumberNotice(message.id)),
        )
    }
}

/**
 * "You added Mara and Jonas" (MSGR-6.4-ANDROID): a centred, muted system row without a bubble, its names joined by
 * :core's AddMembersRules with this locale's "and".
 */
@Composable
private fun MembersAddedRow(message: MessageRow) {
    val names = AddMembersRules.namesOf(message.body)
    val and = stringResource(R.string.add_members_and)
    val text =
        if (names.isEmpty()) {
            stringResource(R.string.add_members_row_unnamed)
        } else {
            stringResource(R.string.add_members_row, AddMembersRules.joinNames(names, and))
        }
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().testTag(ConversationTags.message(message.id)),
    )
}

/**
 * Swipe right to reply: dragging a bubble right moves it with the finger, and letting go past the threshold quotes
 * it. The same action is offered to accessibility services as "Reply".
 */
@Composable
private fun SwipeToReply(
    message: MessageRow,
    actions: ConversationActions,
    content: @Composable () -> Unit,
) {
    val threshold = with(LocalDensity.current) { MsgrDimens.swipeToReplyThreshold.toPx() }
    var drag by remember(message.id) { mutableFloatStateOf(0f) }
    val reply = stringResource(R.string.conversation_reply)
    Box(
        modifier =
        Modifier
            .offset { IntOffset(drag.coerceAtMost(threshold).roundToInt(), 0) }
            .pointerInput(message.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (drag >= threshold) actions.onReply(message)
                        drag = 0f
                    },
                    onDragCancel = { drag = 0f },
                    onHorizontalDrag = { _, amount -> drag = (drag + amount).coerceAtLeast(0f) },
                )
            }.semantics {
                customActions =
                    listOf(
                        CustomAccessibilityAction(reply) {
                            actions.onReply(message)
                            true
                        },
                    )
            },
    ) {
        content()
    }
}

// detekt LongMethod: the artboard's two bubble layouts (outgoing / incoming) side by side, each quote, body, preview
// card (MSGR-5.12-ANDROID) and meta line; splitting them would separate the two layouts the design pairs.
@Suppress("LongMethod")
@Composable
private fun TextBubble(
    message: MessageRow,
    outgoing: Boolean,
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
) {
    val failed = outgoing && message.status == MessageStatus.Failed
    // Who a quote names: "You", or the conversation's title.
    val you = stringResource(R.string.conversation_you)
    val quoteAuthor = if (message.quote?.authorAci == state.selfAci) you else state.title
    // MSGR-21.1-ANDROID: a sent bubble entering starts as the composer field (surface fill, text ink, its corners).
    val (fill, shapeProgress) = if (outgoing) sendLook(LocalMessageEntrance.current) else 1f to 1f
    // MSGR-27.11-ANDROID: the settled fill is the shared accent fade; entering, each stop fades in from the surface.
    val outgoingFill = accentFillBrush(fill)
    val outgoingInk = lerp(MsgrColors.text, MsgrColors.onAccent, fill)
    // MSGR-5.10-ANDROID: a text's web links are tappable spans; the Unsupported placeholder is never linked. On the
    // accent bubble the link takes the body's own ink, told apart by its underline.
    val body =
        if (message.kind == MessageKind.Unsupported) {
            AnnotatedString(MessageKind.UNSUPPORTED_TEXT)
        } else {
            rememberLinkedBody(message.body.orEmpty(), if (outgoing) outgoingInk else MsgrColors.accent)
        }
    val shape = if (outgoing) sendShape(shapeProgress) else incomingShape
    // MSGR-27.2-ANDROID: a sent bubble's fill grows 1dp while held (drawn before the clip); a received one never does.
    // MSGR-27.14-ANDROID: a received bubble is the received-bubble (recv) fade, not the neutral control fade.
    val bubble =
        Modifier
            .widthIn(max = MsgrDimens.bubbleMaxWidth)
            .pressFill(if (outgoing) outgoingFill else recvFillBrush(), shape, enabled = outgoing)
            .clip(shape)
            .clickable(enabled = failed, role = Role.Button) { actions.onRetry(message) }
    if (outgoing) {
        Column(
            modifier =
            bubble.padding(
                start = MsgrDimens.outgoingBubblePadding,
                top = MsgrDimens.outgoingBubblePadding,
                end = MsgrDimens.outgoingBubblePadding,
                bottom = MsgrDimens.outgoingBubbleBottomPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.outgoingBubbleGap),
        ) {
            message.quote?.let { QuoteBlock(quoteAuthor, it.text, accentProgress = fill) }
            StoryQuote(message, state, accentProgress = fill)
            Text(
                text = body,
                style = MsgrTypography.body,
                color = outgoingInk,
                modifier = Modifier.padding(horizontal = MsgrDimens.outgoingTextInset),
            )
            PreviewCard(message, outgoing = true, state.images)
            Text(
                text = format.outgoingMeta(message),
                style = MsgrTypography.meta,
                color = lerp(MsgrColors.muted, MsgrColors.onAccentMuted, fill),
                modifier = Modifier.align(Alignment.End).padding(horizontal = MsgrDimens.outgoingTextInset),
            )
        }
    } else {
        Column(
            modifier =
            bubble.padding(
                horizontal = MsgrDimens.incomingBubbleHorizontal,
                vertical = MsgrDimens.incomingBubbleVertical,
            ),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.incomingBubbleGap),
        ) {
            message.quote?.let { QuoteBlock(quoteAuthor, it.text, accentProgress = 0f) }
            StoryQuote(message, state, accentProgress = 0f)
            Text(text = body, style = MsgrTypography.body, color = MsgrColors.text)
            PreviewCard(message, outgoing = false, state.images)
            Text(
                text = format.incomingMeta(message),
                style = MsgrTypography.meta,
                color = MsgrColors.recvMuted,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

/**
 * The quoted message above a bubble's body: its ink, leading rule and fill follow the sent bubble's fill. A story
 * quote (MSGR-23.5-ANDROID, StoryQuote) has no [author] line.
 */
@Composable
internal fun QuoteBlock(
    author: String?,
    text: String,
    accentProgress: Float,
    modifier: Modifier = Modifier,
) {
    val ink = lerp(MsgrColors.text, MsgrColors.onAccent, accentProgress)
    // The rule is drawn in the accent; inside an accent bubble that would vanish, so it takes the bubble's ink.
    val rule = lerp(MsgrColors.accent, MsgrColors.onAccent, accentProgress)
    Row(
        modifier =
        modifier
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(MsgrDimens.quoteCorner))
            .background(lerp(MsgrColors.quoteOnSurface, MsgrColors.quoteOnAccent, accentProgress)),
    ) {
        Box(modifier = Modifier.width(MsgrDimens.quoteRule).fillMaxHeight().background(rule))
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.quoteHorizontal, vertical = MsgrDimens.quoteVertical),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.quoteGap),
        ) {
            author?.let {
                Text(text = it, style = MsgrTypography.quote, fontWeight = FontWeight.SemiBold, color = ink)
            }
            Text(text = text, style = MsgrTypography.quote, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
