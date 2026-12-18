package app.msgr.android.ui.camera

import android.content.Context
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.messaging.MediaConfigSync
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.theme.CameraSendDimens

/**
 * The options row's HD toggle (MSGR-31.7-ANDROID, CameraSend.dc.html L55 + `onPill`): a 44dp pill reading "HD", white
 * with dark ink while [on] and the camera's dark chip with white ink while off. It is a switch whose accessible name is
 * the state ("High quality on" / "High quality off"); the glyph is decorative. [enabled] false (a send is under way)
 * leaves it drawn and inert. With [style]'s motion off the fill is flat, like every camera control. Drawn by
 * [CameraPillToggle] (MSGR-11.254-ANDROID).
 */
@Composable
internal fun CameraHdToggle(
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
        label = stringResource(if (on) R.string.camera_send_hd_on else R.string.camera_send_hd_off),
        glyph = stringResource(R.string.camera_send_hd_glyph),
        look = HdLook,
        tag = CameraTags.HD,
        modifier = modifier,
    )
}

private val HdLook =
    CameraPillLook(
        shape = RoundedCornerShape(CameraSendDimens.hdRadius),
        glyphStyle = CameraSendDimens.hdStyle,
        frame = Modifier.height(CameraSendDimens.hdHeight).widthIn(min = CameraSendDimens.hdMinWidth),
        inner = Modifier.padding(horizontal = CameraSendDimens.hdPadding),
    )

/**
 * Reads the stored HD default once for [state]'s capture (a new capture is a new state, so it reads again and starts
 * from the default again) and seeds it; [CameraSendState.seedHd] ignores it once the user has tapped the toggle. The
 * effect runs on Main, but [MediaConfigSync.hdDefault] hops to IO for the settings read itself (MSGR-11.254-ANDROID).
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
