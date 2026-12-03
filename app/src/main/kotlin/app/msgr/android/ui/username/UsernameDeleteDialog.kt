package app.msgr.android.ui.username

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
import app.msgr.android.ui.theme.pressRaised

/**
 * Confirms "Delete username" (MSGR-3.9-ANDROID) before [onConfirm] calls DELETE /accounts/username. A dialog is its
 * own window that the screen's FLAG_SECURE does not reach, so it sets SecureFlagPolicy.SecureOn itself, like
 * RegistrationLockPinDialog.
 */
@Composable
fun UsernameDeleteDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        containerColor = MsgrColors.surface,
        title = { Text(stringResource(R.string.username_delete_title), style = MsgrTypography.title) },
        text = {
            Text(stringResource(R.string.username_delete_body), style = MsgrTypography.body, color = MsgrColors.muted)
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.pressRaised().testTag(UsernameTags.DELETE_CONFIRM)) {
                Text(stringResource(R.string.username_delete_confirm), color = MsgrColors.warn)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pressRaised()) {
                Text(stringResource(R.string.username_cancel))
            }
        },
    )
}
