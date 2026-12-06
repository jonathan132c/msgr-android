package app.msgr.android.ui.camera

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.pressFill
import app.msgr.core.camera.CaptureMode
import app.msgr.core.camera.FlashMode
import app.msgr.core.camera.Lens
import app.msgr.core.camera.ZoomPills
import app.msgr.core.camera.ZoomStop

/**
 * A camera control's click and press (MSGR-31.3-ANDROID): [fill] in [shape] is its press surface, grown 1dp while
 * held (MSGR-27.2), unless [style]'s motion is off ("Remove animations"), when the fill is drawn flat and nothing
 * grows or highlights. [label] is the accessible name.
 */
internal fun Modifier.cameraButton(
    label: String,
    shape: Shape,
    fill: Brush,
    style: CameraStyle,
    onClick: () -> Unit,
): Modifier {
    val surface = if (style.motion) pressFill(fill, shape) else background(fill, shape)
    return surface
        .clickable(
            interactionSource = null,
            indication = style.pressIndication,
            role = Role.Button,
            onClick = onClick,
        ).semantics { contentDescription = label }
}

/** The two pill rows' measurements and roles: zoom stops are radio buttons, the capture modes tabs. */
private enum class PillKind(
    val minWidth: Dp,
    val side: Dp,
    val height: Dp,
    val role: Role,
) {
    Zoom(CameraDimens.zoomPillMinWidth, CameraDimens.zoomPillSide, CameraDimens.zoomPillHeight, Role.RadioButton),
    Mode(0.dp, CameraDimens.modePillSide, CameraDimens.modePillHeight, Role.Tab),
}

/** The top row: Close at the start; Flash (icon + mode word) and Grid at the end, 8dp apart, 54dp from the top. */
@Composable
internal fun CameraTopRow(
    flash: FlashMode,
    grid: Boolean,
    actions: CameraActions,
    style: CameraStyle,
    modifier: Modifier = Modifier,
) {
    val chip = SolidColor(CameraDimens.chip)
    val shape = RoundedCornerShape(CameraDimens.chipRadius)
    Row(
        modifier = modifier.padding(horizontal = CameraDimens.topRowSide),
        horizontalArrangement = Arrangement.spacedBy(CameraDimens.topRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(CameraDimens.topButton)
                .cameraButton(stringResource(R.string.camera_close), shape, chip, style) { actions.onClose() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(CameraIcons.close, contentDescription = null, tint = CameraDimens.ink)
        }
        Spacer(Modifier.weight(1f))
        val word = stringResource(flash.wordRes())
        Row(
            modifier =
            Modifier
                .height(CameraDimens.topButton)
                .cameraButton(stringResource(R.string.camera_flash_description, word), shape, chip, style) {
                    actions.onCycleFlash()
                }
                .padding(start = CameraDimens.flashStart, end = CameraDimens.flashEnd),
            horizontalArrangement = Arrangement.spacedBy(CameraDimens.flashGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(CameraIcons.flash, contentDescription = null, tint = CameraDimens.ink)
            Text(
                text = word,
                style = CameraDimens.zoomStyle.copy(fontSize = CameraDimens.modeStyle.fontSize),
                color = CameraDimens.ink,
                modifier = Modifier.widthIn(min = CameraDimens.flashWordMinWidth),
            )
        }
        val gridLabel = stringResource(if (grid) R.string.camera_grid_hide else R.string.camera_grid_show)
        Box(
            modifier =
            Modifier
                .size(CameraDimens.topButton)
                .cameraButton(gridLabel, shape, chip, style) { actions.onToggleGrid() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(CameraIcons.grid, contentDescription = null, tint = CameraDimens.ink)
        }
    }
}

/**
 * The status chip: a lock and "Nothing is saved until you send", a polite live region (31.5 adds recording). At least
 * 30dp high and kept inside the screen's 12dp sides; a large font wraps the text and grows the chip, never clips it.
 */
@Composable
internal fun CameraStatusChip(modifier: Modifier = Modifier) {
    val text = stringResource(R.string.camera_status_idle)
    Row(
        modifier =
        modifier
            .padding(horizontal = CameraDimens.topRowSide)
            .heightIn(min = CameraDimens.statusHeight)
            .background(CameraDimens.chip, RoundedCornerShape(CameraDimens.chipRadius))
            .padding(horizontal = CameraDimens.statusSide, vertical = CameraDimens.statusVertical)
            .clearAndSetSemantics {
                contentDescription = text
                liveRegion = LiveRegionMode.Polite
            }.testTag(CameraTags.STATUS),
        horizontalArrangement = Arrangement.spacedBy(CameraDimens.statusGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(CameraIcons.lock, contentDescription = null, tint = CameraDimens.ink)
        Text(
            text = text,
            style = CameraDimens.statusStyle,
            color = CameraDimens.ink,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/**
 * The zoom pills the bound lens supports (AC7), a radio group; the nearest stop is checked, white with dark ink. Each
 * pill's touch box is 44dp around the artboard's 32dp pill.
 */
@Composable
internal fun CameraZoomPills(
    stops: List<ZoomStop>,
    ratio: Float,
    actions: CameraActions,
    style: CameraStyle,
    modifier: Modifier = Modifier,
) {
    if (stops.isEmpty()) return
    val checked = ZoomPills.selected(stops, ratio)
    Row(
        modifier =
        modifier
            .background(CameraDimens.chip, RoundedCornerShape(CameraDimens.zoomRadius))
            .padding(horizontal = CameraDimens.zoomPadding)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(CameraDimens.zoomGap),
    ) {
        stops.forEach { stop ->
            val text = PillText(stop.label, stringResource(R.string.camera_zoom, stop.spoken))
            Pill(text, stop == checked, PillKind.Zoom, style) { actions.onZoom(stop.ratio) }
        }
    }
}

/** A pill's drawn text (".5", "PHOTO") and its accessible name ("Zoom 0.5×", "Photo"). */
private class PillText(
    val shown: String,
    val spoken: String,
)

/**
 * One zoom or mode pill: [text] in a 32dp pill (white with dark ink when [selected]) centred in a 44dp touch box,
 * selectable in [kind]'s role.
 */
@Composable
private fun Pill(
    text: PillText,
    selected: Boolean,
    kind: PillKind,
    style: CameraStyle,
    onClick: () -> Unit,
) {
    val label = text.spoken
    val fill = if (selected) CameraDimens.pillSelected else Color.Transparent
    Box(
        modifier =
        Modifier
            .defaultMinSize(minWidth = MinTouchTarget, minHeight = MinTouchTarget)
            .selectable(
                selected = selected,
                interactionSource = null,
                indication = style.pressIndication,
                role = kind.role,
                onClick = onClick,
            ).clearAndSetSemantics {
                contentDescription = label
                this.selected = selected
                role = kind.role
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
            Modifier
                .defaultMinSize(minWidth = kind.minWidth)
                .height(kind.height)
                .background(fill, RoundedCornerShape(kind.height / 2))
                .padding(horizontal = kind.side),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text.shown,
                style = if (kind == PillKind.Mode) CameraDimens.modeStyle else CameraDimens.zoomStyle,
                color = if (selected) CameraDimens.pillSelectedInk else CameraDimens.ink,
                maxLines = 1,
            )
        }
    }
}

/** Photo / Video (32dp uppercase pills, tabs). Photo is selected; Video is present but inert until MSGR-31.5. */
@Composable
internal fun CameraModePills(
    mode: CaptureMode,
    style: CameraStyle,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(CameraDimens.modeGap),
    ) {
        listOf(CaptureMode.PHOTO to R.string.camera_mode_photo, CaptureMode.VIDEO to R.string.camera_mode_video)
            .forEach { (each, name) ->
                val label = stringResource(name)
                // MSGR-31.5-ANDROID makes Video record; until then neither pill changes anything.
                Pill(PillText(label.uppercase(), label), each == mode, PillKind.Mode, style) {}
            }
    }
}

/** The photo picker tile: 52dp, a 2dp white-70% border over the artboard's grey fade. */
@Composable
internal fun CameraPickerButton(
    actions: CameraActions,
    style: CameraStyle,
) {
    val shape = RoundedCornerShape(CameraDimens.pickerRadius)
    val fade = Brush.linearGradient(listOf(CameraDimens.pickerFadeStart, CameraDimens.pickerFadeEnd))
    Box(
        modifier =
        Modifier
            .size(CameraDimens.picker)
            .cameraButton(stringResource(R.string.camera_picker), shape, fade, style) { actions.onPickPhoto() }
            .border(CameraDimens.pickerBorder, CameraDimens.pickerBorderColor, shape),
    )
}

/**
 * The shutter: an 84dp white ring around the 66dp white disc (Photo). While pressed the disc shrinks, animated over
 * the artboard's 200 ms — snapped, never animated, with Remove animations on. Never grows: it is its own feedback.
 * While disabled (camera refused, or a photo being taken) ring and disc are dimmed to DISABLED_CONTENT_ALPHA
 * (MSGR-11.221), the alpha before the border and the disc so both fade, as BackupsButtons does.
 */
@Composable
internal fun CameraShutter(
    actions: CameraActions,
    style: CameraStyle,
    enabled: Boolean,
) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    val target = if (pressed) CameraDimens.shutterPressedFill else CameraDimens.shutterFill
    val animated by animateDpAsState(target, tween(CameraDimens.SHUTTER_ANIMATION_MS), label = "shutter")
    val fill = if (style.motion) animated else target
    val label = stringResource(R.string.camera_shutter)
    Box(
        modifier =
        Modifier
            .size(CameraDimens.shutter)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .border(CameraDimens.shutterRing, CameraDimens.ink, CircleShape)
            .clickable(
                interactionSource = presses,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = actions::onShutter,
            ).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(fill).background(CameraDimens.ink, CircleShape))
    }
}

/** Flip camera: 52dp round chip; its name says which lens it switches to. */
@Composable
internal fun CameraFlipButton(
    lens: Lens,
    actions: CameraActions,
    style: CameraStyle,
) {
    val label = stringResource(if (lens == Lens.REAR) R.string.camera_flip_to_front else R.string.camera_flip_to_rear)
    Box(
        modifier =
        Modifier
            .size(CameraDimens.flip)
            .cameraButton(label, CircleShape, SolidColor(CameraDimens.chip), style) { actions.onFlip() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(CameraIcons.flip, contentDescription = null, tint = CameraDimens.ink)
    }
}

private fun FlashMode.wordRes(): Int = when (this) {
    FlashMode.AUTO -> R.string.camera_flash_auto
    FlashMode.ON -> R.string.camera_flash_on
    FlashMode.OFF -> R.string.camera_flash_off
}
