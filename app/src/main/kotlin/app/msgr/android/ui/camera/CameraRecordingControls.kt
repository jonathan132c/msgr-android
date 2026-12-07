package app.msgr.android.ui.camera

import androidx.annotation.StringRes
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.core.camera.CaptureMode
import app.msgr.core.camera.RecordingAnnouncement
import app.msgr.core.camera.RecordingTimer

/**
 * The shutter (MSGR-31.3-ANDROID, recording MSGR-31.5-ANDROID): an 84dp white ring. Photo: a 66dp white disc that
 * shrinks while pressed; a tap takes a photo, a hold past the long-press timeout records for as long as it is held
 * (dragging up zooms in). Video: the disc is the warn fade; a tap starts recording, a second tap stops, and while
 * recording the disc becomes a 30dp square with 8dp corners. Every change animates over the artboard's 200 ms, and
 * with Remove animations on it is instant. Its description is Take photo, or Start / Stop recording in Video mode.
 * While disabled (camera refused, or a photo being taken) ring and disc are dimmed to DISABLED_CONTENT_ALPHA
 * (MSGR-11.221), the alpha before the border and the disc so both fade, as BackupsButtons does. A keyboard or D-pad
 * user can focus it while enabled and take a photo (or start / stop recording) with D-pad centre, Enter or Space, as
 * the clickable it replaced allowed, with no indication drawn (MSGR-11.224-ANDROID).
 */
@Composable
internal fun CameraShutter(
    ui: CameraUi,
    actions: CameraActions,
    style: CameraStyle,
    enabled: Boolean,
) {
    val current by rememberUpdatedState(actions)
    val video = ui.state.mode == CaptureMode.VIDEO
    val recording = ui.recording != null
    var pressed by remember { mutableStateOf(false) }
    val size = shutterDiscSize(recording = recording, pressed = pressed && !video)
    val corner = if (recording) CameraDimens.shutterRecordingRadius else size / 2
    val spec: AnimationSpec<Dp> = tween(CameraDimens.SHUTTER_ANIMATION_MS)
    val animatedSize by animateDpAsState(size, spec, label = "shutterSize")
    val animatedCorner by animateDpAsState(corner, spec, label = "shutterCorner")
    // Remove animations: the target is drawn in the same frame the state changes (no snap one frame late).
    val shownSize = if (style.motion) animatedSize else size
    val shownCorner = if (style.motion) animatedCorner else corner
    val fill = if (video || recording) warnFade else SolidColor(CameraDimens.ink)
    val label = stringResource(shutterLabelRes(video, recording))
    val doublingPx = with(LocalDensity.current) { CameraDimens.holdZoomDoubling.toPx() }
    Box(
        modifier =
        Modifier
            .size(CameraDimens.shutter)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .border(CameraDimens.shutterRing, CameraDimens.ink, CircleShape)
            .pointerInput(enabled, video) {
                if (!enabled) return@pointerInput
                shutterGestures(holdable = !video, doublingPx = doublingPx, onPressed = { pressed = it }) { current }
            }.shutterKeys(enabled) { current.onShutter() }
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick {
                    if (enabled) current.onShutter()
                    enabled
                }
                if (!enabled) disabled()
            }.testTag(CameraTags.SHUTTER),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(shownSize).background(fill, RoundedCornerShape(shownCorner)))
    }
}

/** The hardware keys that activate a focused shutter, the ones clickable() answered (MSGR-11.224-ANDROID). */
private val activationKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar)

/**
 * Keyboard / D-pad access to the shutter (MSGR-11.224-ANDROID): focusable while [enabled], and an activation key's
 * release is [onActivate]. The key handler sits before the focus target so it receives the focused node's keys.
 */
private fun Modifier.shutterKeys(
    enabled: Boolean,
    onActivate: () -> Unit,
): Modifier = onKeyEvent {
    val activates = enabled && it.type == KeyEventType.KeyUp && it.key in activationKeys
    if (activates) onActivate()
    activates
}.focusable(enabled)

/** The disc's target size: the recording square, the pressed Photo disc, or the resting disc. */
private fun shutterDiscSize(recording: Boolean, pressed: Boolean): Dp = when {
    recording -> CameraDimens.shutterRecording
    pressed -> CameraDimens.shutterPressedFill
    else -> CameraDimens.shutterFill
}

/**
 * A tap (onShutter) is a press released before the long-press timeout; in Photo mode ([holdable]) a press held past it
 * is a hold: onShutterHold, then every move's upward travel, in units of [doublingPx], to onHoldDrag until the finger
 * lifts or the gesture is cancelled, then onShutterRelease. A cancelled tap does nothing. [actions] is read per event.
 * The disc is un-pressed however the gesture ends, also when this coroutine is cancelled mid-press because the
 * pointerInput's `enabled` or `video` key flipped (MSGR-11.224-ANDROID); a second false is harmless.
 */
private suspend fun PointerInputScope.shutterGestures(
    holdable: Boolean,
    doublingPx: Float,
    onPressed: (Boolean) -> Unit,
    actions: () -> CameraActions,
) {
    try {
        shutterGestureLoop(holdable, doublingPx, onPressed, actions)
    } finally {
        onPressed(false)
    }
}

/** The gesture loop of [shutterGestures], which resets the press however it ends. */
private suspend fun PointerInputScope.shutterGestureLoop(
    holdable: Boolean,
    doublingPx: Float,
    onPressed: (Boolean) -> Unit,
    actions: () -> CameraActions,
) {
    val onTap = { actions().onShutter() }
    val onHold = { actions().onShutterHold() }
    val onDrag = { upPx: Float -> actions().onHoldDrag(upPx / doublingPx) }
    val onRelease = { actions().onShutterRelease() }
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        onPressed(true)
        var cancelled = false
        val up =
            if (holdable) {
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation().also { if (it == null) cancelled = true }
                }
            } else {
                waitForUpOrCancellation().also { if (it == null) cancelled = true }
            }
        if (up != null || cancelled) {
            onPressed(false)
            if (up != null) {
                up.consume()
                onTap()
            }
            return@awaitEachGesture
        }
        onHold()
        val start: Offset = down.position
        do {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            onDrag(start.y - change.position.y)
            change.consume()
        } while (change.pressed)
        onPressed(false)
        onRelease()
    }
}

/**
 * The status chip while recording, per Camera.dc.html: a red 8dp dot (pulsing 1.0 → 0.35 opacity over 1.2 s, still
 * with Remove animations on) and the elapsed / limit timer in JetBrains Mono ("00:07 / 01:00"), plus "Recording
 * without sound" when RECORD_AUDIO was refused. It is a polite live region whose description is the latest
 * announcement (Recording started, 10 seconds left, Recording stopped), so TalkBack is not read the timer every second;
 * the drawn timer is hidden from accessibility.
 */
@Composable
internal fun RecordingChip(
    recording: RecordingUi,
    style: CameraStyle,
    modifier: Modifier = Modifier,
) {
    val announcement = recording.announcement?.let { stringResource(announcementRes(it)) }
    val noSound = stringResource(R.string.camera_recording_no_sound)
    val description = listOfNotNull(announcement, noSound.takeIf { !recording.audio }).joinToString(". ")
    val dot = dotAlpha(style.motion)
    Row(
        modifier =
        modifier
            .padding(horizontal = CameraDimens.topRowSide)
            .heightIn(min = CameraDimens.statusHeight)
            .background(CameraDimens.chip, RoundedCornerShape(CameraDimens.chipRadius))
            .padding(horizontal = CameraDimens.statusSide, vertical = CameraDimens.statusVertical)
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            }.testTag(CameraTags.STATUS),
        horizontalArrangement = Arrangement.spacedBy(CameraDimens.statusGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(CameraDimens.recordingDot)
                .graphicsLayer { alpha = dot.value }
                .background(CameraDimens.warn1, CircleShape)
                .testTag(CameraTags.RECORDING_DOT),
        )
        Text(
            text = RecordingTimer.label(recording.elapsedMs),
            style = CameraDimens.recordingTimerStyle,
            color = CameraDimens.ink,
            maxLines = 1,
            modifier = Modifier.semantics { hideFromAccessibility() }.testTag(CameraTags.RECORDING_TIMER),
        )
        if (!recording.audio) {
            Text(
                text = noSound,
                style = CameraDimens.statusStyle,
                color = CameraDimens.ink,
                modifier =
                Modifier
                    .weight(1f, fill = false)
                    .semantics { hideFromAccessibility() }
                    .testTag(CameraTags.RECORDING_NO_SOUND),
            )
        }
    }
}

/** The dot's opacity: the artboard's 1.2 s ease-in-out pulse, or a constant 1 with motion off. */
@Composable
private fun dotAlpha(motion: Boolean): State<Float> {
    if (!motion) return remember { mutableStateOf(1f) }
    val pulse = rememberInfiniteTransition(label = "recordingDot")
    return pulse.animateFloat(
        initialValue = 1f,
        targetValue = CameraDimens.RECORDING_DOT_DIM,
        animationSpec =
        infiniteRepeatable(tween(CameraDimens.RECORDING_PULSE_MS / 2, easing = EaseInOut), RepeatMode.Reverse),
        label = "recordingDotAlpha",
    )
}

/** The warn fade at the artboard's 135deg: warn1 at the top-start corner, warn2 at the bottom-end. */
private val warnFade: Brush =
    Brush.linearGradient(listOf(CameraDimens.warn1, CameraDimens.warn2), Offset.Zero, Offset.Infinite)

/** The shutter's accessible name: Take photo in Photo mode; Start / Stop recording in Video mode. */
@StringRes
internal fun shutterLabelRes(
    video: Boolean,
    recording: Boolean,
): Int = when {
    recording -> R.string.camera_shutter_stop_recording
    video -> R.string.camera_shutter_start_recording
    else -> R.string.camera_shutter
}

/** The hint under the shutter: Photo's, "Tap to record" in Video mode, "Tap to stop. Up to 1 minute." recording. */
@StringRes
internal fun hintRes(ui: CameraUi): Int = when {
    ui.state.mode != CaptureMode.VIDEO -> R.string.camera_hint
    ui.recording != null -> R.string.camera_hint_recording
    else -> R.string.camera_hint_video
}

/** The live region's words for each announcement. */
@StringRes
internal fun announcementRes(announcement: RecordingAnnouncement): Int = when (announcement) {
    RecordingAnnouncement.STARTED -> R.string.camera_recording_started
    RecordingAnnouncement.TEN_SECONDS_LEFT -> R.string.camera_recording_ten_seconds
    RecordingAnnouncement.STOPPED -> R.string.camera_recording_stopped
}
