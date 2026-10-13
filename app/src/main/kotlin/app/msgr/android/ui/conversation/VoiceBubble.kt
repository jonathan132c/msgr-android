package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.VoiceSpeed
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageRow

/**
 * A voice note (MSGR-5.4-ANDROID), per the Conversation artboard: play/pause, the waveform, and "0:03 · 1x" — the
 * note's length and the current speed, a 44dp tappable label cycling 1x → 1.5x → 2x. Play is enabled once the note is
 * stored here (downloaded, or this device's own recording).
 */
@Composable
internal fun VoiceBubble(
    message: MessageRow,
    outgoing: Boolean,
    voice: VoicePlayback,
    actions: ConversationActions,
) {
    val durationMs = message.body?.toLongOrNull() ?: message.attachments.firstOrNull()?.pointer?.durationMs ?: 0L
    val ready = message.attachments.firstOrNull()?.state == AttachmentState.Ready
    val playing = voice.playing && voice.messageId == message.id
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
                .clickable(enabled = ready, role = Role.Button) { actions.onTogglePlay(message) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (playing) ConversationIcons.pause else ConversationIcons.play,
                contentDescription =
                stringResource(if (playing) R.string.conversation_pause_voice else R.string.conversation_play_voice),
                tint = MsgrColors.onAccent,
            )
        }
        Waveform(Modifier.weight(1f))
        SpeedLabel(ChatListFormat.duration(durationMs), voice.speed, actions)
    }
}

/** The artboard's 24 bars; the first few drawn in the accent as "played". */
@Composable
private fun Waveform(modifier: Modifier) {
    Row(
        modifier = modifier.height(MsgrDimens.waveformHeight),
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
}

/** "0:03 · 1x": tapping it moves to the next speed. At least 44dp in both directions. */
@Composable
private fun SpeedLabel(
    duration: String,
    speed: VoiceSpeed,
    actions: ConversationActions,
) {
    val description = stringResource(R.string.conversation_voice_speed, speed.label)
    Box(
        modifier =
        Modifier
            .widthIn(min = MsgrDimens.speedLabelMinWidth)
            .heightIn(min = MinTouchTarget)
            .clickable(role = Role.Button, onClick = actions::onCycleSpeed)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.conversation_voice_meta, duration, speed.label),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
        )
    }
}
