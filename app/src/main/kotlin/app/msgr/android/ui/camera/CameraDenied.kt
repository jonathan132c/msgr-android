package app.msgr.android.ui.camera

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.pressFill

/**
 * What the viewfinder says when it shows no live camera (MSGR-31.3-ANDROID): the one-line rationale while the CAMERA
 * ask is up, the in-screen message with "Open Settings" once it was refused (never a black viewfinder), a camera that
 * would not bind, or a photo that failed. Nothing while all is well.
 */
@Composable
internal fun CameraMessage(
    ui: CameraUi,
    actions: CameraActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = CameraDimens.sheetMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CameraDimens.captureRowTop),
    ) {
        when {
            ui.access == CameraAccess.Asking -> Message(R.string.camera_rationale, CameraTags.RATIONALE)
            ui.access == CameraAccess.Denied -> {
                Message(R.string.camera_denied, CameraTags.DENIED)
                OpenSettingsButton(actions)
            }
            ui.notice == CameraNotice.BindFailed -> Message(R.string.camera_bind_failed, CameraTags.UNAVAILABLE)
            ui.notice == CameraNotice.CaptureFailed ->
                Message(R.string.camera_capture_failed, CameraTags.CAPTURE_FAILED)
            ui.notice == CameraNotice.RecordFailed ->
                Message(R.string.camera_record_failed, CameraTags.RECORD_FAILED)
            ui.notice == CameraNotice.QrUserNotFound -> Message(R.string.camera_qr_user_failed, CameraTags.QR_NOTICE)
            else -> Unit
        }
    }
}

@Composable
private fun Message(
    @StringRes text: Int,
    tag: String,
) {
    Text(
        text = stringResource(text),
        style = CameraDimens.statusStyle.copy(fontSize = CameraDimens.modeStyle.fontSize),
        color = CameraDimens.ink,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
    )
}

/**
 * "Open Settings": the app's system details page, where CAMERA can be allowed; the grant is re-read on return. Its
 * press grows 1dp like the camera's controls, and not at all with motion off.
 */
@Composable
private fun OpenSettingsButton(actions: CameraActions) {
    val shape = RoundedCornerShape(CameraDimens.chipRadius)
    val style = CameraStyle(rememberMotionEnabled(), LocalIndication.current)
    val fill = SolidColor(CameraDimens.pillSelected)
    Box(
        modifier =
        Modifier
            .defaultMinSize(minWidth = MinTouchTarget, minHeight = MinTouchTarget)
            .then(if (style.motion) Modifier.pressFill(fill, shape) else Modifier.background(fill, shape))
            .clickable(
                interactionSource = null,
                indication = style.pressIndication,
                role = Role.Button,
                onClick = actions::onOpenSettings,
            ).padding(horizontal = CameraDimens.flashEnd)
            .testTag(CameraTags.OPEN_SETTINGS),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.camera_open_settings),
            style = CameraDimens.modeStyle,
            color = CameraDimens.pillSelectedInk,
        )
    }
}
