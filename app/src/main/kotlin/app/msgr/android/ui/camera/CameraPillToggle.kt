package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.pressFill

/**
 * The one pill switch the review's options row draws twice (MSGR-11.254-ANDROID; CameraSend.dc.html `onPill`, users
 * MSGR-31.7-ANDROID's HD and MSGR-31.20-ANDROID's View once): white with dark ink while [on], the camera's dark chip
 * with white ink while off, a `Role.Switch` named [label] whose [glyph] is decorative. [enabled] false leaves it drawn
 * and inert: it reaches [pressFill] too (MSGR-11.251-ANDROID), whose own pointer tracking would otherwise grow the pill
 * under a tap that `toggleable` ignores during a send. With [style]'s motion off the fill is flat. The modifier order
 * decides the press fill's, the semantics' and the padding's bounds, so it is exactly what each toggle shipped with.
 */
// detekt LongParameterList: the state (on, enabled, style, onToggle), two strings, the look, the tag and a modifier.
@Suppress("LongParameterList")
@Composable
internal fun CameraPillToggle(
    on: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    onToggle: () -> Unit,
    label: String,
    glyph: String,
    look: CameraPillLook,
    tag: String,
    modifier: Modifier = Modifier,
) {
    val fill = SolidColor(if (on) CameraSendDimens.toggleOn else CameraSendDimens.toggleOff)
    val surface =
        if (style.motion) {
            Modifier.pressFill(fill, look.shape, enabled = enabled)
        } else {
            Modifier.background(fill, look.shape)
        }
    Box(
        modifier =
        modifier
            .then(look.frame)
            .then(surface)
            .toggleable(
                value = on,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = style.pressIndication,
                onValueChange = { onToggle() },
            ).semantics { contentDescription = label }
            .testTag(tag)
            .then(look.inner),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = look.glyphStyle,
            color = if (on) CameraSendDimens.toggleOnInk else CameraSendDimens.toggleOffInk,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}
