package app.msgr.android.ui.call

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.msgr.android.R
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.warnFillBrush
import app.msgr.core.chatlist.ChatListFormat

/** Which part of a call the screen shows (MSGR-8.2-ANDROID). */
enum class CallPhase {
    /** This device's offer is ringing at the peer. */
    Calling,

    /** The peer's offer is ringing here: Answer / Decline instead of the in-call controls. */
    Incoming,

    /** Media flows; the duration runs. */
    Connected,

    /** The call is over; the screen closes. */
    Ended,
}

/** Everything the call screen renders (MSGR-8.2-ANDROID): plain values, so a test renders any state without a call. */
data class CallUiState(
    val peerName: String,
    val phase: CallPhase,
    /** "Always relay calls" forced relay-only ICE: the status line reads "Encrypted · relayed". */
    val relayed: Boolean,
    /** Time connected, for the running duration. */
    val durationMs: Long = 0L,
    /** A video call (the incoming text says so). */
    val video: Boolean = false,
    val muted: Boolean = false,
    val cameraOn: Boolean = false,
    /** The peer's audio has been above the threshold for 300 ms (:core's SpeakingDetector). */
    val remoteSpeaking: Boolean = false,
    val localSpeaking: Boolean = false,
    /** This account's initials for the self tile; blank shows "You", as the artboard does. */
    val selfInitials: String = "",
    /** Minimized into picture-in-picture: only the tiles are drawn. */
    val compact: Boolean = false,
)

/** What the call screen's controls do (MSGR-8.2-ANDROID); the route wires them to the call runtime. */
interface CallActions {
    /** "Minimize call": picture-in-picture. */
    fun onMinimize()

    /** "Mute microphone" / "Unmute microphone". */
    fun onToggleMute()

    /** "Turn camera on" / "Turn camera off". */
    fun onToggleCamera()

    /** "Leave": hangs up (or cancels the outgoing ring). */
    fun onLeave()

    /** "Answer" a ringing call. */
    fun onAnswer() = Unit

    /** "Decline" a ringing call. */
    fun onDecline() = Unit
}

/**
 * The call screen under FLAG_SECURE (MSGR-8.2-ANDROID): no screenshot or recents thumbnail of a call, whatever the
 * block_screenshots setting says. The route draws this; a test renders it with a fake state.
 */
@Composable
fun SecureCallScreen(
    state: CallUiState,
    actions: CallActions,
    remoteVideo: (@Composable () -> Unit)? = null,
    localVideo: (@Composable () -> Unit)? = null,
) {
    SecureWindow()
    CallScreen(state, actions, remoteVideo, localVideo)
}

/**
 * The 1:1 in-call layout of the Call artboard (MSGR-8.2-ANDROID) — its group-only chrome (Raise hand, Share screen,
 * Copy call link, "+7", "View everyone") left out: "Minimize call" and the peer's name over the lock-and-status line
 * ("Encrypted · relayed" when relay is forced, else "Encrypted"), the running duration, a large remote tile with a
 * small self tile ("Camera off" while the camera is off), "muted" / "speaking" labels, and the control bar — Mute,
 * Camera and the warn-colored Leave (Answer / Decline while a call rings here). Stateless; every target is at least
 * 44dp in both dimensions. Every colour is the active theme's (MSGR-25.3-ANDROID), light in light mode.
 */
@Composable
fun CallScreen(
    state: CallUiState,
    actions: CallActions,
    remoteVideo: (@Composable () -> Unit)? = null,
    localVideo: (@Composable () -> Unit)? = null,
) {
    // Edge to edge (MSGR-11.33-ANDROID): the shell gives the call route no insets, so the background is drawn first and
    // reaches under both system bars, then this screen pads the status bar and the navigation bar exactly once each.
    // Picture-in-picture (compact) has no status bar to clear.
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.callBackground)
            .then(if (state.compact) Modifier else Modifier.statusBarsPadding())
            .padding(
                top = if (state.compact) 0.dp else MsgrDimens.callTopPadding,
                start = MsgrDimens.callHorizontalPadding,
                end = MsgrDimens.callHorizontalPadding,
            ).navigationBarsPadding()
            .padding(bottom = if (state.compact) 0.dp else MsgrDimens.callBottomPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.callGap),
    ) {
        if (!state.compact) CallHeader(state, actions)
        CallTiles(state, remoteVideo, localVideo, Modifier.weight(1f))
        if (!state.compact && state.phase != CallPhase.Ended) {
            if (state.phase == CallPhase.Incoming) RingingControls(actions) else InCallControls(state, actions)
        }
    }
}

/** Header: Minimize call, the name over the status line (one 44dp+ node), and the duration. */
@Composable
private fun CallHeader(
    state: CallUiState,
    actions: CallActions,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(MsgrDimens.callHeaderHeight),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.callHeaderGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphButton(CallIcons.minimize, stringResource(R.string.call_minimize), Color.Transparent, actions::onMinimize)
        Column(
            modifier =
            Modifier
                .weight(1f)
                .heightIn(min = MinTouchTarget)
                .semantics(mergeDescendants = true) { heading() }
                .testTag(CallTags.TITLE),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.callTitleGap, Alignment.CenterVertically),
        ) {
            Text(
                text = state.peerName,
                style = MsgrTypography.title,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(MsgrDimens.callStatusGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(imageVector = CallIcons.lock, contentDescription = null, tint = MsgrColors.accent)
                val status = if (state.relayed) R.string.call_status_relayed else R.string.call_status_encrypted
                Text(
                    text = stringResource(status),
                    style = MsgrTypography.caption,
                    color = MsgrColors.accent,
                )
            }
        }
        Text(
            text = durationText(state),
            style = MsgrTypography.mono,
            color = MsgrColors.text,
            modifier = Modifier.testTag(CallTags.DURATION),
        )
    }
}

@Composable
private fun durationText(state: CallUiState): String = when (state.phase) {
    CallPhase.Calling -> stringResource(R.string.call_calling)
    CallPhase.Incoming ->
        stringResource(if (state.video) R.string.call_incoming_video else R.string.call_incoming_voice)
    CallPhase.Connected -> ChatListFormat.duration(state.durationMs)
    CallPhase.Ended -> stringResource(R.string.call_ended)
}

/** The artboard's control bar for a call that rings out or is connected: Mute, Camera, then Leave at the end. */
@Composable
private fun InCallControls(
    state: CallUiState,
    actions: CallActions,
) {
    ControlBar {
        GlyphButton(
            if (state.muted) CallIcons.micOff else CallIcons.mic,
            stringResource(if (state.muted) R.string.call_unmute else R.string.call_mute),
            MsgrColors.surface2,
            actions::onToggleMute,
        )
        GlyphButton(
            if (state.cameraOn) CallIcons.cameraOn else CallIcons.cameraOff,
            stringResource(if (state.cameraOn) R.string.call_camera_off else R.string.call_camera_on),
            MsgrColors.surface2,
            actions::onToggleCamera,
        )
        Spacer(Modifier.weight(1f))
        // The warn fade with white ink (MSGR-27.9-ANDROID).
        Pill(stringResource(R.string.call_leave), warnFillBrush(), MsgrColors.onWarn, actions::onLeave)
    }
}

/** While a call rings here: Decline (warn, as Leave) and Answer (accent) in the same bar. */
@Composable
private fun RingingControls(actions: CallActions) {
    ControlBar {
        Pill(stringResource(R.string.call_decline), warnFillBrush(), MsgrColors.onWarn, actions::onDecline)
        Spacer(Modifier.weight(1f))
        Pill(stringResource(R.string.call_answer), accentFillBrush(), MsgrColors.onAccent, actions::onAnswer)
    }
}

@Composable
private fun ControlBar(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MsgrDimens.callControlBarCorner))
            .background(MsgrColors.surface)
            .padding(MsgrDimens.callControlBarPadding)
            .testTag(CallTags.CONTROLS),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.callControlGap),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** A 52dp square control (44dp in the header) with one glyph, described for TalkBack. */
@Composable
private fun GlyphButton(
    icon: ImageVector,
    description: String,
    background: Color,
    onClick: () -> Unit,
) {
    val size = if (background == Color.Transparent) MinTouchTarget else MsgrDimens.callControlSize
    Box(
        modifier =
        Modifier
            .size(size)
            .clip(RoundedCornerShape(MsgrDimens.callControlCorner))
            .background(background)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = description, tint = MsgrColors.text)
    }
}

/** A 52dp-tall text pill: Leave, Answer, Decline. */
@Composable
private fun Pill(
    label: String,
    background: Brush,
    content: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .height(MsgrDimens.callControlSize)
            .widthIn(min = MsgrDimens.callControlSize)
            // MSGR-27.2-ANDROID: the fill grows 1dp while held, unclipped.
            .pressFill(background, RoundedCornerShape(MsgrDimens.callControlCorner))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = MsgrDimens.callLeavePadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = MsgrTypography.bodyStrong, color = content)
    }
}
