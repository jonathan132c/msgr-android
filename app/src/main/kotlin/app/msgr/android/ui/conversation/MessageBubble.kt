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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlin.math.roundToInt

/** Bubble corners: the small "tail" corner sits top-start for incoming and top-end for outgoing (the artboard). */
private val incomingShape =
    RoundedCornerShape(
        topStart = MsgrDimens.bubbleTailCorner,
        topEnd = MsgrDimens.bubbleCorner,
        bottomEnd = MsgrDimens.bubbleCorner,
        bottomStart = MsgrDimens.bubbleCorner,
    )
private val outgoingShape =
    RoundedCornerShape(
        topStart = MsgrDimens.bubbleCorner,
        topEnd = MsgrDimens.bubbleTailCorner,
        bottomEnd = MsgrDimens.bubbleCorner,
        bottomStart = MsgrDimens.bubbleCorner,
    )

/**
 * One row of the message list, by kind: timer change, text bubble, unsupported, or an attachment placeholder.
 *
 * Only a Text row can be replied to (swipe or the accessibility "Reply" action, MSGR-11.18-ANDROID): a quote carries
 * the quoted message's body, and an Unsupported row has none while a voice placeholder's is its duration in ms — so
 * replying to them would send the peer an empty or meaningless quote. Placeholders get reply back, with a proper
 * quote, when attachments land (MSGR-5.4-ANDROID).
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
    if (message.kind == MessageKind.SafetyNumberChange) {
        SafetyNumberNotice(message, state.title)
        return
    }
    Box(
        modifier = Modifier.fillMaxWidth().testTag(ConversationTags.message(message.id)),
        contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (message.kind == MessageKind.Text) {
            SwipeToReply(message, actions) { MessageContent(message, outgoing, state, format, actions) }
        } else {
            MessageContent(message, outgoing, state, format, actions)
        }
    }
}

/** The bubble or placeholder a non-timer row renders as, with or without the swipe-to-reply wrapper. */
@Composable
private fun MessageContent(
    message: MessageRow,
    outgoing: Boolean,
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
) {
    when (message.kind) {
        MessageKind.VoicePlaceholder -> VoicePlaceholder(message, outgoing)
        MessageKind.ViewOncePlaceholder -> ViewOncePlaceholder(outgoing)
        else -> TextBubble(message, outgoing, state, format, actions)
    }
}

/** "You set disappearing messages to 1 week": centred, muted, with the timer glyph. */
@Composable
private fun TimerRow(
    message: MessageRow,
    outgoing: Boolean,
    peerTitle: String,
) {
    val seconds = message.body?.toIntOrNull() ?: 0
    val label = ConversationFormat.timerLabel(seconds)
    val name = ConversationFormat.firstName(peerTitle)
    val text =
        when {
            seconds <= 0 && outgoing -> stringResource(R.string.conversation_timer_off_by_you)
            seconds <= 0 -> stringResource(R.string.conversation_timer_off_by_peer, name)
            outgoing -> stringResource(R.string.conversation_timer_set_by_you, label)
            else -> stringResource(R.string.conversation_timer_set_by_peer, name, label)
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

@Composable
private fun TextBubble(
    message: MessageRow,
    outgoing: Boolean,
    state: ConversationUiState,
    format: ConversationFormat,
    actions: ConversationActions,
) {
    val failed = outgoing && message.status == MessageStatus.Failed
    val body = if (message.kind == MessageKind.Unsupported) MessageKind.UNSUPPORTED_TEXT else message.body.orEmpty()
    val bubble =
        Modifier
            .widthIn(max = MsgrDimens.bubbleMaxWidth)
            .clip(if (outgoing) outgoingShape else incomingShape)
            .background(if (outgoing) MsgrColors.accent else MsgrColors.surface2)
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
            message.quote?.let { QuoteBlock(it.authorAci, it.text, state, onAccent = true) }
            Text(
                text = body,
                style = MsgrTypography.body,
                color = MsgrColors.onAccent,
                modifier = Modifier.padding(horizontal = MsgrDimens.outgoingTextInset),
            )
            Text(
                text = format.outgoingMeta(message),
                style = MsgrTypography.meta,
                color = MsgrColors.onAccentMuted,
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
            message.quote?.let { QuoteBlock(it.authorAci, it.text, state, onAccent = false) }
            Text(text = body, style = MsgrTypography.body, color = MsgrColors.text)
            Text(
                text = format.time(message.sentAt),
                style = MsgrTypography.meta,
                color = MsgrColors.muted,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

/** The quoted message above a bubble's body: author (semibold) and excerpt, with a left rule. */
@Composable
private fun QuoteBlock(
    authorAci: String,
    text: String,
    state: ConversationUiState,
    onAccent: Boolean,
) {
    val author = if (authorAci == state.selfAci) stringResource(R.string.conversation_you) else state.title
    val ink = if (onAccent) MsgrColors.onAccent else MsgrColors.text
    // The rule is drawn in the accent; inside an accent bubble that would vanish, so it takes the bubble's ink.
    val rule = if (onAccent) MsgrColors.onAccent else MsgrColors.accent
    Row(
        modifier =
        Modifier
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(MsgrDimens.quoteCorner))
            .background(if (onAccent) MsgrColors.quoteOnAccent else MsgrColors.quoteOnSurface),
    ) {
        Box(modifier = Modifier.width(MsgrDimens.quoteRule).fillMaxHeight().background(rule))
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.quoteHorizontal, vertical = MsgrDimens.quoteVertical),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.quoteGap),
        ) {
            Text(text = author, style = MsgrTypography.quote, fontWeight = FontWeight.SemiBold, color = ink)
            Text(text = text, style = MsgrTypography.quote, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A voice note until attachments land (MSGR-5.4-ANDROID): play button, waveform, "0:42 · 1x". */
@Composable
private fun VoicePlaceholder(
    message: MessageRow,
    outgoing: Boolean,
) {
    val duration = ChatListFormat.duration(message.body?.toLongOrNull() ?: 0L)
    Row(
        modifier =
        Modifier
            .width(MsgrDimens.voiceBubbleWidth)
            .clip(if (outgoing) outgoingShape else incomingShape)
            .background(MsgrColors.surface2)
            .padding(
                start = MsgrDimens.voiceBubblePadding,
                top = MsgrDimens.voiceBubblePadding,
                bottom = MsgrDimens.voiceBubblePadding,
                end = MsgrDimens.voiceBubbleEndPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.voiceGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.composerControlSize)
                .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
                .background(MsgrColors.accent)
                .clickable(enabled = false, role = Role.Button) {},
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ConversationIcons.play,
                contentDescription = stringResource(R.string.conversation_play_voice),
                tint = MsgrColors.onAccent,
            )
        }
        Row(
            modifier = Modifier.weight(1f).height(MsgrDimens.waveformHeight),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.waveformBarGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MsgrDimens.waveformBars.forEachIndexed { index, height ->
                val played = index < MsgrDimens.WAVEFORM_PLAYED_BARS
                Box(
                    modifier =
                    Modifier
                        .width(MsgrDimens.waveformBarWidth)
                        .height(height)
                        .clip(RoundedCornerShape(MsgrDimens.waveformBarCorner))
                        .background(if (played) MsgrColors.accent else MsgrColors.waveformIdle),
                )
            }
        }
        Text(
            text = stringResource(R.string.conversation_voice_meta, duration),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
        )
    }
}

/** A view-once photo until attachments land (MSGR-5.4-ANDROID): a dashed accent pill. */
@Composable
private fun ViewOncePlaceholder(outgoing: Boolean) {
    val corner = with(LocalDensity.current) { MsgrDimens.bubbleCorner.toPx() }
    Row(
        modifier =
        Modifier
            .height(MsgrDimens.viewOnceHeight)
            .drawBehind {
                val dash = MsgrDimens.viewOnceDash.toPx()
                drawRoundRect(
                    color = MsgrColors.accent,
                    cornerRadius = CornerRadius(corner),
                    style =
                    Stroke(
                        width = MsgrDimens.viewOnceBorder.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
                    ),
                )
            }.padding(start = MsgrDimens.viewOnceStartPadding, end = MsgrDimens.viewOnceEndPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.viewOnceGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = ConversationIcons.viewOnce, contentDescription = null, tint = MsgrColors.accent)
        val label = if (outgoing) R.string.conversation_view_once_sent else R.string.conversation_view_once
        Text(text = stringResource(label), style = MsgrTypography.body, color = MsgrColors.accent)
    }
}

/** "<Name> is typing", start-aligned and muted. */
@Composable
internal fun TypingRow(peerTitle: String) {
    Text(
        text = stringResource(R.string.conversation_typing, ConversationFormat.firstName(peerTitle)),
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
