package app.msgr.android.ui.registration

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.msgr.android.R
import app.msgr.android.registration.PhoneMessage
import app.msgr.android.registration.RegistrationFlowState
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.pressRaised
import java.util.Locale

/**
 * Registration step 1: a country picker and the number. [onSubmit] gets the raw number and the picked ISO country;
 * RegistrationFlowState normalizes it to E.164 and shows "Enter a valid number" instead of continuing when it can't.
 */
@Composable
fun PhoneScreen(
    state: RegistrationFlowState,
    onSubmit: (number: String, countryIso: String) -> Unit,
) {
    // The number itself is deliberately not saveable: it stays out of the saved-instance-state bundle.
    var number by remember { mutableStateOf("") }
    var countryIso by rememberSaveable { mutableStateOf(state.defaultCountryIso) }
    val now = rememberNow(state.clock, state.retryAtMs)

    RegistrationScreenLayout(
        title = stringResource(R.string.registration_phone_title),
        body = stringResource(R.string.registration_phone_body),
    ) {
        CountryPicker(countryIso = countryIso, onPick = { countryIso = it })
        OutlinedTextField(
            value = number,
            onValueChange = {
                number = it
                state.clearPhoneMessage()
            },
            label = { Text(stringResource(R.string.registration_phone_label)) },
            singleLine = true,
            isError = state.phoneMessage == PhoneMessage.InvalidNumber,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
            textStyle = MsgrTypography.body,
            modifier =
            Modifier
                .fillMaxWidth()
                .testTag(RegistrationTags.PHONE_FIELD),
        )
        // "Try again in N s" lapses with the wait itself, like CodeScreen's: never "0 s" beside an enabled Continue.
        val shown = state.phoneMessage?.takeUnless { it == PhoneMessage.RateLimited && now >= state.retryAtMs }
        shown?.let { message ->
            val text =
                when (message) {
                    PhoneMessage.InvalidNumber -> stringResource(R.string.registration_phone_invalid)
                    PhoneMessage.TooManyAttempts -> stringResource(R.string.registration_too_many_attempts)
                    PhoneMessage.StartAgain -> stringResource(R.string.registration_start_again)
                    PhoneMessage.RateLimited ->
                        stringResource(R.string.registration_try_again_in, secondsUntil(state.retryAtMs, now))
                    PhoneMessage.Network -> stringResource(R.string.registration_network_error)
                    PhoneMessage.Unexpected -> stringResource(R.string.registration_unexpected_error)
                }
            RegistrationError(text)
        }
        RegistrationButton(
            text = stringResource(R.string.registration_continue),
            enabled = !state.busy && number.isNotBlank() && now >= state.retryAtMs,
            onClick = { onSubmit(number, countryIso) },
        )
    }
}

/** A dropdown of ISO countries by display name; the ISO code is what PhoneNumberUtils needs as the default region. */
@Composable
private fun CountryPicker(
    countryIso: String,
    onPick: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val countries = remember { Locale.getISOCountries().sortedBy { displayName(it) } }
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.heightIn(min = MinTouchTarget).pressRaised(),
        ) {
            Text(
                text = stringResource(R.string.registration_country_label) + ": " + displayName(countryIso),
                style = MsgrTypography.body,
                color = MsgrColors.text,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            countries.forEach { iso ->
                DropdownMenuItem(
                    text = { Text(displayName(iso), style = MsgrTypography.body) },
                    onClick = {
                        onPick(iso)
                        expanded = false
                    },
                    // MSGR-27.2-ANDROID: Material's ripple is off, so the menu item takes the raised press.
                    modifier = Modifier.pressRaised(RectangleShape),
                )
            }
        }
    }
}

private fun displayName(iso: String): String = Locale("", iso).displayCountry.ifEmpty { iso }
