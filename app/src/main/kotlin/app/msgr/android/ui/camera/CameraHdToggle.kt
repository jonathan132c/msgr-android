package app.msgr.android.ui.camera

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.msgr.android.messaging.MediaConfigSync
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.pressFill

/**
 * The options row's HD toggle (MSGR-31.7-ANDROID, CameraSend.dc.html L55 + `onPill`): a 44dp pill reading "HD", white
 * with dark ink while [on] and the camera's dark chip with white ink while off. It is a switch whose accessible name is
 * the state ("High quality on" / "High quality off"); the glyph is decorative. [enabled] false (a send is under way)
 * leaves it drawn and inert. With [style]'s motion off the fill is flat, like every camera control.
 */
@Composable
internal fun CameraHdToggle(
    on: Boolean,
    enabled: Boolean,
    style: CameraStyle,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(if (on) R.string.camera_send_hd_on else R.string.camera_send_hd_off)
    val shape = RoundedCornerShape(CameraSendDimens.hdRadius)
    val fill = SolidColor(if (on) CameraSendDimens.toggleOn else CameraSendDimens.toggleOff)
    // enabled reaches pressFill too (as CameraViewOnceToggle, MSGR-11.251): its own pointer tracking would otherwise
    // grow the pill under a tap that toggleable ignores during a send.
    val surface =
        if (style.motion) Modifier.pressFill(fill, shape, enabled = enabled) else Modifier.background(fill, shape)
    Box(
        modifier =
        modifier
            .height(CameraSendDimens.hdHeight)
            .widthIn(min = CameraSendDimens.hdMinWidth)
            .then(surface)
            .toggleable(
                value = on,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = null,
                indication = style.pressIndication,
                onValueChange = { onToggle() },
            ).semantics { contentDescription = label }
            .testTag(CameraTags.HD)
            .padding(horizontal = CameraSendDimens.hdPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.camera_send_hd_glyph),
            style = CameraSendDimens.hdStyle,
            color = if (on) CameraSendDimens.toggleOnInk else CameraSendDimens.toggleOffInk,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/**
 * Reads the stored HD default once for [state]'s capture (a new capture is a new state, so it reads again and starts
 * from the default again) and seeds it; [CameraSendState.seedHd] ignores it once the user has tapped the toggle.
 */
@Composable
internal fun SeedHdDefault(
    state: CameraSendState,
    hdDefault: suspend () -> Boolean,
) {
    LaunchedEffect(state) { state.seedHd(hdDefault()) }
}

/** The production source of [SeedHdDefault]: the last fetched `media.hdDefault`, off when none or unreadable. */
internal fun productionHdDefault(context: Context): suspend () -> Boolean = {
    Messaging.guarded("hd_default_read_failed") { MediaConfigSync.hdDefault(context) } ?: false
}
