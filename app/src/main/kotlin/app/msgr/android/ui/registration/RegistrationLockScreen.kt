package app.msgr.android.ui.registration

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import app.msgr.android.R
import app.msgr.android.registration.CodeMessage
import app.msgr.android.registration.RegistrationFlowState
import app.msgr.android.ui.theme.MsgrTypography

private const val PIN_MIN_DIGITS = 4
private const val PIN_MAX_DIGITS = 8
private const val MILLIS_PER_HOUR = 3_600_000L
private const val HOURS_PER_DAY = 24L

/**
 * Registration step 3, shown on a 423: "This number has a registration lock", the time until the lock lapses in days
 * and hours (from the server's timeRemaining), and a 4–8 digit PIN that [onSubmit] resends as registrationLock.pin.
 * A further 423 keeps the user here with "Wrong PIN" and the updated remaining time.
 */
@Composable
fun RegistrationLockScreen(
    state: RegistrationFlowState,
    onSubmit: (pin: String) -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    val (days, hours) = daysAndHours(state.lockTimeRemainingMs)
    val now = rememberNow(state.clock, state.retryAtMs)

    RegistrationScreenLayout(
        title = stringResource(R.string.registration_lock_title),
        body =
        stringResource(
            R.string.registration_lock_body,
            pluralStringResource(R.plurals.registration_lock_days, days, days),
            pluralStringResource(R.plurals.registration_lock_hours, hours, hours),
        ),
    ) {
        OutlinedTextField(
            value = pin,
            onValueChange = { typed -> pin = typed.filter(Char::isDigit).take(PIN_MAX_DIGITS) },
            label = { Text(stringResource(R.string.registration_pin_label)) },
            singleLine = true,
            isError = state.wrongPin,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            textStyle = MsgrTypography.body,
            modifier =
            Modifier
                .fillMaxWidth()
                .testTag(RegistrationTags.PIN_FIELD),
        )
        if (state.wrongPin) RegistrationError(stringResource(R.string.registration_wrong_pin))
        // Every other failed Unlock (offline, unexpected status, failed credential save) lands in codeMessage.
        state.codeMessage?.let { message ->
            val text =
                when (message) {
                    CodeMessage.Incorrect -> stringResource(R.string.registration_code_incorrect)
                    CodeMessage.Network -> stringResource(R.string.registration_network_error)
                    CodeMessage.Unexpected -> stringResource(R.string.registration_unexpected_error)
                }
            RegistrationError(text)
        }
        if (now < state.retryAtMs) {
            RegistrationError(stringResource(R.string.registration_try_again_in, secondsUntil(state.retryAtMs, now)))
        }
        RegistrationButton(
            text = stringResource(R.string.registration_pin_submit),
            enabled = !state.busy && pin.length in PIN_MIN_DIGITS..PIN_MAX_DIGITS && now >= state.retryAtMs,
            onClick = { onSubmit(pin) },
        )
    }
}

/**
 * Splits [remainingMs] into whole days and hours, rounding up to the next hour so a live lock never reads
 * "0 hours".
 */
internal fun daysAndHours(remainingMs: Long): Pair<Int, Int> {
    val totalHours = (remainingMs + MILLIS_PER_HOUR - 1).coerceAtLeast(0) / MILLIS_PER_HOUR
    return (totalHours / HOURS_PER_DAY).toInt() to (totalHours % HOURS_PER_DAY).toInt()
}
