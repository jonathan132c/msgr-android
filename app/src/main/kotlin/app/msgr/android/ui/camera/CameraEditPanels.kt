package app.msgr.android.ui.camera

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth

/**
 * The tool that is on, as its panel (MSGR-31.22-ANDROID; ticket-derived, the artboard draws only the toolbar): Crop
 * and rotate shows the ratio chips and Rotate, Draw the width chips, Undo stroke and the colour swatches. Drawn at the
 * capture area's bottom, above the options row. Every target is at least 44dp. [freeSeed] is the rectangle a Free crop
 * starts from when chosen after a preset.
 */
@Composable
internal fun CameraEditPanel(
    state: CameraEditState,
    enabled: Boolean,
    style: CameraStyle,
    freeSeed: () -> NormRect?,
    modifier: Modifier = Modifier,
) {
    // Text has no panel: its entry field is TextEntryField, placed by the overlay.
    if (state.tool == EditTool.None || state.tool == EditTool.Text) return
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = CameraSendDimens.editPanelSide)
            .testTag(CameraTags.EDIT_PANEL),
        verticalArrangement = Arrangement.spacedBy(CameraSendDimens.editPanelRowGap),
    ) {
        when (state.tool) {
            EditTool.Crop -> CropPanel(state, enabled, style, freeSeed)
            EditTool.Draw -> DrawPanel(state, enabled, style)
            EditTool.None, EditTool.Text -> Unit
        }
    }
}

@Composable
private fun CropPanel(
    state: CameraEditState,
    enabled: Boolean,
    style: CameraStyle,
    freeSeed: () -> NormRect?,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.editPanelGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionChip(
            label = stringResource(R.string.camera_edit_rotate),
            icon = CameraSendIcons.rotate,
            enabled = enabled,
            style = style,
            tag = CameraTags.EDIT_ROTATE,
            onClick = state::rotate,
        )
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.editPanelGap),
        ) {
            CropRatio.entries.forEach { choice ->
                val label = stringResource(choice.label)
                ChoiceChip(
                    selected = state.ratio == choice,
                    enabled = enabled,
                    style = style,
                    label = label,
                    tag = CameraTags.cropRatio(choice.name),
                    onSelect = { state.selectRatio(choice, if (choice == CropRatio.Free) freeSeed() else null) },
                ) {
                    Text(
                        text = label,
                        style = CameraSendDimens.editRatioStyle,
                        color = chipInk(state.ratio == choice),
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawPanel(
    state: CameraEditState,
    enabled: Boolean,
    style: CameraStyle,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.editPanelGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionChip(
            label = stringResource(R.string.camera_edit_undo),
            icon = CameraSendIcons.undo,
            enabled = enabled && state.canUndo,
            style = style,
            tag = CameraTags.EDIT_UNDO,
            onClick = state::undo,
        )
        Row(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.editPanelGap),
        ) {
            PenWidth.entries.forEach { width ->
                val selected = state.penWidth == width
                ChoiceChip(
                    selected = selected,
                    enabled = enabled,
                    style = style,
                    label = stringResource(width.label),
                    tag = CameraTags.penWidth(width.name),
                    onSelect = { state.selectWidth(width) },
                ) {
                    Box(
                        modifier =
                        Modifier
                            .size(CameraSendDimens.penLineLength, CameraSendDimens.penLine(width))
                            .background(chipInk(selected), CircleShape),
                    )
                }
            }
        }
    }
    Row(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.editPanelGap),
    ) {
        PenColour.entries.forEach { colour -> Swatch(colour, state.penColour == colour, enabled, style, state) }
    }
}

/** A pen colour: a 44dp target around a 26dp disc, ringed in white while in use, dimmed and inert unless [enabled]. */
@Composable
private fun Swatch(
    colour: PenColour,
    selected: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    state: CameraEditState,
) {
    val label = stringResource(colour.label)
    Box(
        modifier =
        Modifier
            .size(CameraSendDimens.editPanelSize)
            .alpha(if (enabled) 1f else CameraSendDimens.DISABLED_ALPHA)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = null,
                indication = style.pressIndication,
                onClick = { state.selectColour(colour) },
            ).semantics { contentDescription = label }
            .testTag(CameraTags.penColour(colour.name)),
        contentAlignment = Alignment.Center,
    ) {
        // The one in use has a white ring AROUND its disc, so it reads even for the white pen.
        val ring =
            if (selected) {
                Modifier.border(CameraSendDimens.swatchRing, CameraSendDimens.cropLineColour, CircleShape)
            } else {
                Modifier
            }
        Box(
            modifier = Modifier.size(CameraSendDimens.swatchSize + CameraSendDimens.swatchGap).then(ring),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                Modifier
                    .size(CameraSendDimens.swatchSize)
                    .background(CameraSendDimens.pen(colour), CircleShape)
                    .border(CameraSendDimens.swatchOutlineWidth, CameraSendDimens.swatchOutline, CircleShape),
            )
        }
    }
}

/** A panel's one-shot button (Rotate, Undo stroke): a 44dp chip with a glyph, dimmed and inert unless [enabled]. */
// detekt LongParameterList: the chip's name, glyph, state, look, tag and tap.
@Suppress("LongParameterList")
@Composable
private fun ActionChip(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    style: CameraStyle,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .size(CameraSendDimens.editPanelSize)
            .alpha(if (enabled) 1f else CameraSendDimens.DISABLED_ALPHA)
            .editChipSurface(on = false, enabled = enabled, style = style, shape = chipShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = null,
                indication = style.pressIndication,
                onClick = onClick,
            ).semantics { contentDescription = label }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = CameraDimens.ink)
    }
}

/**
 * One of a radio group's chips: at least 44dp each way, white while [selected], the camera chip otherwise; dimmed and
 * inert unless [enabled], as [ActionChip] is.
 */
// detekt LongParameterList: the chip's state, look, name, tag, pick and content.
@Suppress("LongParameterList")
@Composable
private fun ChoiceChip(
    selected: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    label: String,
    tag: String,
    onSelect: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier =
        Modifier
            .height(CameraSendDimens.editPanelSize)
            .widthIn(min = CameraSendDimens.editPanelSize)
            .alpha(if (enabled) 1f else CameraSendDimens.DISABLED_ALPHA)
            .editChipSurface(on = selected, enabled = enabled, style = style, shape = chipShape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = null,
                indication = style.pressIndication,
                onClick = onSelect,
            ).semantics { contentDescription = label }
            .testTag(tag)
            .padding(horizontal = CameraSendDimens.editPanelSide),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

private val chipShape: Shape = RoundedCornerShape(CameraSendDimens.editPanelRadius)

private fun chipInk(on: Boolean) = if (on) CameraSendDimens.toggleOnInk else CameraSendDimens.toggleOffInk

@get:StringRes
private val CropRatio.label: Int
    get() =
        when (this) {
            CropRatio.Free -> R.string.camera_edit_ratio_free
            CropRatio.Original -> R.string.camera_edit_ratio_original
            CropRatio.Square -> R.string.camera_edit_ratio_square
            CropRatio.FourThree -> R.string.camera_edit_ratio_four_three
            CropRatio.SixteenNine -> R.string.camera_edit_ratio_sixteen_nine
        }

@get:StringRes
private val PenWidth.label: Int
    get() =
        when (this) {
            PenWidth.Thin -> R.string.camera_edit_width_thin
            PenWidth.Medium -> R.string.camera_edit_width_medium
            PenWidth.Thick -> R.string.camera_edit_width_thick
        }

@get:StringRes
private val PenColour.label: Int
    get() =
        when (this) {
            PenColour.White -> R.string.camera_edit_colour_white
            PenColour.InkBlue -> R.string.camera_edit_colour_blue
            PenColour.InkPurple -> R.string.camera_edit_colour_purple
            PenColour.Warn1 -> R.string.camera_edit_colour_red
            PenColour.TintGreen -> R.string.camera_edit_colour_green
        }
