package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * The options row's View once toggle (MSGR-31.20-ANDROID, CameraSend.dc.html L54 + `onPill`): a 44dp circle reading
 * "1", white with dark ink while [on] and the camera's dark chip with white ink while off. It is a switch whose
 * accessible name is the state ("View once on" / "View once off"); the glyph is decorative. [enabled] false (a send is
 * under way) leaves it drawn and inert, and its press fill does not grow under a tap (MSGR-11.251-ANDROID). With
 * [style]'s motion off the fill is flat, like every camera control.
 */
@Composable
internal fun CameraViewOnceToggle(
    on: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(if (on) R.string.camera_send_view_once_on else R.string.camera_send_view_once_off)
    val shape = RoundedCornerShape(CameraSendDimens.viewOnceRadius)
    val fill = SolidColor(if (on) CameraSendDimens.toggleOn else CameraSendDimens.toggleOff)
    // pressFill tracks its own pointer and key presses, independent of toggleable, so it is told the toggle is disabled
    // (MSGR-11.251-ANDROID); otherwise it grows under a tap the switch ignores. A disabled fill still draws at rest.
    val surface =
        if (style.motion) Modifier.pressFill(fill, shape, enabled = enabled) else Modifier.background(fill, shape)
    Box(
        modifier =
        modifier
            .size(CameraSendDimens.viewOnceSize)
            .then(surface)
            .toggleable(
                value = on,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = style.pressIndication,
                onValueChange = { onToggle() },
            ).semantics { contentDescription = label }
            .testTag(CameraTags.VIEW_ONCE),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.camera_send_view_once_glyph),
            style = CameraSendDimens.viewOnceStyle,
            color = if (on) CameraSendDimens.toggleOnInk else CameraSendDimens.toggleOffInk,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}
