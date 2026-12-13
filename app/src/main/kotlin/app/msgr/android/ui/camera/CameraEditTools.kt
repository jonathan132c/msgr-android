package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.pressFill

/**
 * The review's edit toolbar (MSGR-31.22-ANDROID, CameraSend.dc.html L47-L48 + `onPill`): Crop and rotate and Draw as
 * 44dp chips in [CameraSendTopRow]'s `tools` slot, then (MSGR-31.23-ANDROID) Add text, glyph "Aa". Each is a switch
 * whose accessible name is fixed ("Crop and rotate", "Draw", "Add text") and whose state is its toggle state; the
 * glyph is decorative. Turning one on turns the others off. A photo gets all three; a clip ([video]) gets Add text
 * ONLY, since text is the one edit that can be burned into frames. [enabled] false (a send is under way) leaves them
 * drawn and inert.
 */
@Composable
internal fun RowScope.CameraEditToolbar(
    state: CameraEditState,
    enabled: Boolean,
    style: CameraStyle,
    video: Boolean,
) {
    if (!video) {
        EditToolChip(
            on = state.tool == EditTool.Crop,
            enabled = enabled,
            style = style,
            label = stringResource(R.string.camera_edit_crop),
            glyph = stringResource(R.string.camera_edit_crop_glyph),
            tag = CameraTags.EDIT_CROP,
        ) { state.toggle(EditTool.Crop) }
        EditToolChip(
            on = state.tool == EditTool.Draw,
            enabled = enabled,
            style = style,
            label = stringResource(R.string.camera_edit_draw),
            glyph = stringResource(R.string.camera_edit_draw_glyph),
            tag = CameraTags.EDIT_DRAW,
        ) { state.toggle(EditTool.Draw) }
    }
    EditToolChip(
        on = state.tool == EditTool.Text,
        enabled = enabled,
        style = style,
        label = stringResource(R.string.camera_edit_text),
        glyph = stringResource(R.string.camera_edit_text_glyph),
        tag = CameraTags.EDIT_TEXT,
    ) { state.toggle(EditTool.Text) }
}

/**
 * The review's tools slot (MSGR-31.23-ANDROID): the toolbar for a shown photo (all three tools) or a clip (Add text
 * only); a capture still loading or unreadable has none.
 */
@Composable
internal fun RowScope.CameraReviewTools(
    photo: ReviewPhoto,
    state: CameraEditState,
    enabled: Boolean,
    style: CameraStyle,
) {
    val clip = photo == ReviewPhoto.Video
    if (photo is ReviewPhoto.Shown || clip) CameraEditToolbar(state, enabled, style, video = clip)
}

// detekt LongParameterList: the chip's state, its look, its name and glyph, its tag and the toggle.
@Suppress("LongParameterList")
@Composable
private fun EditToolChip(
    on: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    label: String,
    glyph: String,
    tag: String,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(CameraSendDimens.toolRadius)
    Box(
        modifier =
        Modifier
            .size(CameraSendDimens.toolSize)
            .editChipSurface(on, enabled, style, shape)
            .toggleable(
                value = on,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = style.pressIndication,
                onValueChange = { onToggle() },
            ).semantics { contentDescription = label }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = CameraSendDimens.toolStyle,
            color = if (on) CameraSendDimens.toggleOnInk else CameraSendDimens.toggleOffInk,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/**
 * The edit chips' fill: white .95 while [on], the camera's dark chip otherwise (the `onPill` of View once and HD), with
 * the 1dp press growth unless [style]'s motion is off. [enabled] reaches [pressFill] so a frozen chip never grows.
 */
internal fun Modifier.editChipSurface(
    on: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    shape: Shape,
): Modifier {
    val fill = SolidColor(if (on) CameraSendDimens.toggleOn else CameraSendDimens.toggleOff)
    val surface =
        if (style.motion) Modifier.pressFill(fill, shape, enabled = enabled) else Modifier.background(fill, shape)
    return then(surface)
}
