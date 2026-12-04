package app.msgr.android.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.registration.PinCheck
import app.msgr.core.registration.RegistrationLockPin

/**
 * Asks for a 4-8 digit registration-lock PIN twice (MSGR-3.8-ANDROID) and hands it to [onConfirm] once
 * [RegistrationLockPin.check] passes; otherwise the reason shows inline. A dialog is its own window, so FLAG_SECURE
 * from SecureWindow does not reach it: SecureFlagPolicy.SecureOn keeps the PIN out of screenshots and recents.
 * The PIN is held in plain remember (never rememberSaveable), so it never reaches the saved-instance-state bundle.
 */
@Composable
fun RegistrationLockPinDialog(
    onConfirm: (pin: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<PinCheck?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        containerColor = MsgrColors.surface,
        title = { Text(stringResource(R.string.privacy_pin_title), style = MsgrTypography.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing)) {
                Text(stringResource(R.string.privacy_pin_body), style = MsgrTypography.body, color = MsgrColors.muted)
                PinField(first, R.string.privacy_pin_first, PrivacyTags.PIN_FIRST) {
                    first = it
                    problem = null
                }
                PinField(second, R.string.privacy_pin_second, PrivacyTags.PIN_SECOND) {
                    second = it
                    problem = null
                }
                problem?.let { Text(pinMessage(it), style = MsgrTypography.caption, color = MsgrColors.warn) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val check = RegistrationLockPin.check(first, second)
                    if (check == PinCheck.Ok) onConfirm(first) else problem = check
                },
                modifier = Modifier.pressRaised().testTag(PrivacyTags.PIN_CONFIRM),
            ) { Text(stringResource(R.string.privacy_pin_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pressRaised()) {
                Text(stringResource(R.string.privacy_pin_cancel))
            }
        },
    )
}

@Composable
private fun PinField(
    value: String,
    label: Int,
    tag: String,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        // Filtered to digits and capped one past the maximum, so "too long" can still be reported rather than hidden.
        onValueChange = { typed -> onChange(typed.filter(Char::isDigit).take(RegistrationLockPin.MAX_DIGITS + 1)) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        textStyle = MsgrTypography.body,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(tag),
    )
}

@Composable
private fun pinMessage(check: PinCheck): String = when (check) {
    PinCheck.TooShort -> stringResource(R.string.privacy_pin_too_short)
    PinCheck.TooLong -> stringResource(R.string.privacy_pin_too_long)
    PinCheck.NotDigits -> stringResource(R.string.privacy_pin_not_digits)
    PinCheck.Mismatch -> stringResource(R.string.privacy_pin_mismatch)
    PinCheck.Ok -> ""
}
