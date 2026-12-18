package app.msgr.android.ui.camera

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraSendDimens

/**
 * The options row's View once toggle (MSGR-31.20-ANDROID, CameraSend.dc.html L54 + `onPill`): a 44dp circle reading
 * "1", white with dark ink while [on] and the camera's dark chip with white ink while off. It is a switch whose
 * accessible name is the state ("View once on" / "View once off"); the glyph is decorative. [enabled] false (a send is
 * under way) leaves it drawn and inert, and its press fill does not grow under a tap (MSGR-11.251-ANDROID). With
 * [style]'s motion off the fill is flat, like every camera control. Drawn by [CameraPillToggle] (MSGR-11.254-ANDROID).
 */
@Composable
internal fun CameraViewOnceToggle(
    on: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CameraPillToggle(
        on = on,
        enabled = enabled,
        style = style,
        onToggle = onToggle,
        label = stringResource(if (on) R.string.camera_send_view_once_on else R.string.camera_send_view_once_off),
        glyph = stringResource(R.string.camera_send_view_once_glyph),
        look = ViewOnceLook,
        tag = CameraTags.VIEW_ONCE,
        modifier = modifier,
    )
}

private val ViewOnceLook =
    CameraPillLook(
        shape = RoundedCornerShape(CameraSendDimens.viewOnceRadius),
        glyphStyle = CameraSendDimens.viewOnceStyle,
        frame = Modifier.size(CameraSendDimens.viewOnceSize),
    )
