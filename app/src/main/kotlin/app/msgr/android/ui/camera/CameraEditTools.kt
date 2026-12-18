package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.attachments.LocalFaceFinder
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.pressFill

/**
 * The review's edit toolbar (MSGR-31.22-ANDROID, CameraSend.dc.html L47-L48 + `onPill`): Crop and rotate and Draw as
 * 44dp chips in [CameraSendTopRow]'s `tools` slot, then (MSGR-31.23-ANDROID) Add text, glyph "Aa", then
 * (MSGR-31.9-ANDROID) Blur faces, glyph "◐". Each is a switch whose accessible name is fixed ("Crop and rotate",
 * "Draw", "Add text", "Blur faces") and whose state is its toggle state; the glyph is decorative. Turning Crop, Draw or
 * Text on turns the other two off; Blur faces is its own switch beside them, as the artboard keeps `blur` apart from
 * `tool`. A photo gets all four; a clip ([video]) gets Add text ONLY, since text is the one edit that can be burned
 * into frames (and a clip has no face detection). [enabled] false (a send is under way) leaves them drawn and inert.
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
    if (!video) {
        // The artboard's `blur` state is its own switch, apart from the one exclusive `tool` (CameraSend.dc.html L88).
        EditToolChip(
            on = state.blurOn,
            enabled = enabled,
            style = style,
            label = stringResource(R.string.camera_edit_blur),
            glyph = stringResource(R.string.camera_edit_blur_glyph),
            tag = CameraTags.EDIT_BLUR,
        ) { state.toggleBlur() }
    }
}

/**
 * The review's tools slot (MSGR-31.23-ANDROID): the toolbar for a shown photo (all four tools) or a clip (Add text
 * only); a capture still loading or unreadable has none. A shown photo also carries Blur faces' detection
 * ([BlurDetectionEffect]).
 */
@Composable
internal fun RowScope.CameraReviewTools(
    photo: ReviewPhoto,
    state: CameraEditState,
    enabled: Boolean,
    style: CameraStyle,
) {
    val clip = photo == ReviewPhoto.Video
    if (photo is ReviewPhoto.Shown) BlurDetectionEffect(photo.image, state)
    if (photo is ReviewPhoto.Shown || clip) CameraEditToolbar(state, enabled, style, video = clip)
}

/**
 * Blur faces' detection (MSGR-31.9-ANDROID): each time the switch turns on (a new [CameraEditState.blurGeneration]) the
 * photo goes to [LocalFaceFinder] — on device, in memory, answering on its own dispatcher — and the answer is handed
 * back WITH the generation it was asked for, so an answer that lands after the switch was turned off is dropped.
 * Nothing is stored or logged here; the areas live only in the edit list.
 */
@Composable
private fun BlurDetectionEffect(
    image: ImageBitmap,
    state: CameraEditState,
) {
    val finder = LocalFaceFinder.current
    val generation = state.blurGeneration
    LaunchedEffect(image, generation) {
        if (!state.blurOn) return@LaunchedEffect
        state.detected(generation, finder.find(image.asAndroidBitmap()))
    }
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
