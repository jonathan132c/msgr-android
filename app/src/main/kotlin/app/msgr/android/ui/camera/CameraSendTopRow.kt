package app.msgr.android.ui.camera

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.CameraSendDimens

/**
 * The review's top row (CameraSend.dc.html: `left:12px;right:12px;top:54px;gap:8px`): Retake at the start (a 44dp
 * chip with a chevron) and, at the end, the edit toolbar's slot — a row described "Edit" that [tools] fills
 * (MSGR-31.22-ANDROID puts Crop and rotate and Draw there for a photo, none for a clip; later tools add theirs).
 * Retake is a silent discard back to the camera; while a send runs it does nothing, so the capture being uploaded is
 * never deleted under it.
 */
@Composable
internal fun CameraSendTopRow(
    style: CameraStyle,
    retakeEnabled: Boolean,
    onRetake: () -> Unit,
    modifier: Modifier = Modifier,
    tools: @Composable RowScope.() -> Unit = {},
) {
    val retake = stringResource(R.string.camera_send_retake)
    val edit = stringResource(R.string.camera_send_edit)
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(top = CameraSendDimens.topRowTop)
            .padding(horizontal = CameraSendDimens.topRowSide),
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.topRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(CameraSendDimens.retakeSize)
                .cameraButton(
                    retake,
                    RoundedCornerShape(CameraSendDimens.retakeRadius),
                    SolidColor(CameraDimens.chip),
                    style,
                ) { if (retakeEnabled) onRetake() }
                .testTag(CameraTags.RETAKE),
            contentAlignment = Alignment.Center,
        ) {
            Icon(CameraSendIcons.retake, contentDescription = null, tint = CameraDimens.ink)
        }
        Spacer(Modifier.weight(1f))
        Row(
            modifier =
            Modifier
                // The slot keeps one tool's width while it is empty (until MSGR-31.9), so it is laid out at the end.
                .defaultMinSize(minWidth = CameraSendDimens.toolSize, minHeight = CameraSendDimens.toolSize)
                .semantics { contentDescription = edit }
                .testTag(CameraTags.EDIT_TOOLBAR),
            horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.toolGap),
            verticalAlignment = Alignment.CenterVertically,
            content = tools,
        )
    }
}
