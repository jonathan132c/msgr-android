package app.msgr.android.ui.camera

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.camera.DiscardPrompt

/**
 * "Discard photo?" / "Discard video?" (MSGR-31.19-ANDROID): asked once when an unsent capture is closed (system
 * Back, or a swipe down on the capture), with Discard (deletes the capture) and Keep editing. Back or a tap outside
 * is Keep editing, so a second Back dismisses the question and never stacks another. Its window is secure like the
 * review.
 */
@Composable
internal fun CameraDiscardDialog(
    prompt: DiscardPrompt,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    val title =
        if (prompt == DiscardPrompt.Video) R.string.camera_discard_video_title else R.string.camera_discard_photo_title
    AlertDialog(
        onDismissRequest = onKeepEditing,
        containerColor = MsgrColors.surface,
        title = {
            Text(
                text = stringResource(title),
                style = MsgrTypography.title,
                color = MsgrColors.text,
            )
        },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text(stringResource(R.string.camera_discard_confirm), color = MsgrColors.warn)
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) {
                Text(stringResource(R.string.camera_discard_keep), color = MsgrColors.accent)
            }
        },
        modifier = Modifier.testTag(CameraTags.DISCARD_DIALOG),
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}
