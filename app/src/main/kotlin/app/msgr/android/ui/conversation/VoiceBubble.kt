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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillOr
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.recvFillBrush
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.VoiceSpeed
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageRow

/**
 * A voice note (MSGR-5.4-ANDROID), per the Conversation artboard: play/pause, the waveform, and "0:03 · 1x" — the
 * note's length and the current speed, a 44dp tappable label cycling 1x → 1.5x → 2x. Play is enabled once the note is
 * stored here (downloaded, or this device's own recording); until then (MSGR-11.22-ANDROID) the button is drawn in the
 * composer's muted, disabled look and says whether the note is still downloading or failed, instead of looking live.
 */
@Composable
internal fun VoiceBubble(
    message: MessageRow,
    outgoing: Boolean,
    voice: VoicePlayback,
    actions: ConversationActions,
) {
    val durationMs = message.body?.toLongOrNull() ?: message.attachments.firstOrNull()?.pointer?.durationMs ?: 0L
    val state = message.attachments.firstOrNull()?.state
    val ready = state == AttachmentState.Ready
    val playing = voice.playing && voice.messageId == message.id
    val waiting =
        when {
            ready -> null
            state == AttachmentState.Failed -> stringResource(R.string.conversation_voice_failed)
            else -> stringResource(R.string.conversation_voice_downloading)
        }
    // The "0:03 · 1x" meta ink: recvMuted on the received recv fade (MSGR-27.14-ANDROID), muted on a sent surface2.
    val metaInk = if (outgoing) MsgrColors.muted else MsgrColors.recvMuted
    Row(
        modifier =
        Modifier
            .width(MsgrDimens.voiceBubbleWidth)
            .clip(if (outgoing) outgoingShape else incomingShape)
            // MSGR-27.14-ANDROID: a received voice note's bubble is the recv fade; a sent one keeps its surface2.
            .then(
                if (outgoing) {
                    Modifier.background(MsgrColors.surface2)
                } else {
                    Modifier.background(recvFillBrush())
                },
            )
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
                // MSGR-27.2-ANDROID: a ready play button's fill grows 1dp while held, unclipped.
                .pressFill(
                    accentFillOr(ready, MsgrColors.surface),
                    RoundedCornerShape(MsgrDimens.composerControlCorner),
                    enabled = ready,
                ).clickable(enabled = ready, role = Role.Button) { actions.onTogglePlay(message) }
                .semantics { waiting?.let { stateDescription = it } },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (playing) ConversationIcons.pause else ConversationIcons.play,
                contentDescription =
                stringResource(if (playing) R.string.conversation_pause_voice else R.string.conversation_play_voice),
                tint = if (ready) MsgrColors.onAccent else MsgrColors.muted,
            )
        }
        Waveform(Modifier.weight(1f), outgoing)
        SpeedLabel(ChatListFormat.duration(durationMs), voice.speed, actions, metaInk)
    }
}

/**
 * The artboard's 24 bars; the first few drawn in the accent as "played". Each bar is a thin progress mark (under
 * 4dp thick), so it stays the flat accent, not the fade (MSGR-27.11-ANDROID). A received note's unplayed bars sit on
 * the recv fade, so they take recvWaveformIdle, which reads on it (MSGR-27.14-ANDROID). In dark theme those bars sit
 * only about 2.2:1 from the played accent: declined in MSGR-11.220-ANDROID, since no recvWaveformIdle value reaches
 * 3:1 from accent and 3:1 on recv1 at once (the reason is on MsgrPalette.recvWaveformIdle).
 */
@Composable
private fun Waveform(
    modifier: Modifier,
    outgoing: Boolean,
) {
    val idle = if (outgoing) MsgrColors.waveformIdle else MsgrColors.recvWaveformIdle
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
                    .background(if (played) MsgrColors.accent else idle),
            )
        }
    }
}

/**
 * "0:03 · 1x": tapping it moves to the next speed. At least 44dp in both directions. Its spoken description names the
 * note's length as well as the speed (MSGR-11.22-ANDROID): it replaces the visible text for TalkBack, which otherwise
 * never heard the duration.
 */
@Composable
private fun SpeedLabel(
    duration: String,
    speed: VoiceSpeed,
    actions: ConversationActions,
    ink: Color,
) {
    val description =
        stringResource(
            R.string.conversation_voice_meta_description,
            duration,
            stringResource(R.string.conversation_voice_speed, speed.label),
        )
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
            color = ink,
        )
    }
}
