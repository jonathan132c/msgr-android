package app.msgr.android.ui.registration

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import app.msgr.android.R
import app.msgr.android.registration.CodeMessage
import app.msgr.android.registration.RegistrationFlowState
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/** Digits in an msgr verification code (the server mints exactly six). */
private const val CODE_LENGTH = 6

/**
 * Registration step 2: the six-box code field, "Verify", and "Resend code" — disabled until the server's
 * nextCodeAt (with a countdown) and, after a 429, until retryAfter has elapsed ("Try again in N s"). A 410 is
 * handled by the caller, which pops back to the phone screen with "Too many attempts. Start again."
 */
@Composable
fun CodeScreen(
    state: RegistrationFlowState,
    onVerify: (code: String) -> Unit,
    onResend: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    val waitUntil = maxOf(state.nextCodeAtMs, state.retryAtMs)
    val now = rememberNow(state.clock, waitUntil)

    RegistrationScreenLayout(
        title = stringResource(R.string.registration_code_title),
        body = stringResource(R.string.registration_code_body),
    ) {
        CodeField(code = code, onChange = { code = it })
        state.codeMessage?.let { message ->
            val text =
                when (message) {
                    CodeMessage.Incorrect -> stringResource(R.string.registration_code_incorrect)
                    CodeMessage.Network -> stringResource(R.string.registration_network_error)
                    CodeMessage.Unexpected -> stringResource(R.string.registration_unexpected_error)
                }
            RegistrationError(text)
        }
        RegistrationButton(
            text = stringResource(R.string.registration_verify),
            // Once verified, Verify only retries POST /registration: the code is not resent (and may be gone after a
            // rotation), but a 429's retryAfter still holds.
            enabled = !state.busy && if (state.sessionVerified) now >= state.retryAtMs else code.length == CODE_LENGTH,
            onClick = { onVerify(code) },
        )
        when {
            now < state.retryAtMs ->
                RegistrationError(
                    stringResource(R.string.registration_try_again_in, secondsUntil(state.retryAtMs, now)),
                )
            now < state.nextCodeAtMs ->
                Text(
                    text = stringResource(
                        R.string.registration_resend_countdown,
                        secondsUntil(state.nextCodeAtMs, now),
                    ),
                    style = MsgrTypography.caption,
                    color = MsgrColors.muted,
                )
        }
        // A verified session cannot get another code (the server answers 409), so Resend is hidden.
        if (!state.sessionVerified) {
            RegistrationButton(
                text = stringResource(R.string.registration_resend_code),
                enabled = !state.busy && now >= waitUntil,
                onClick = onResend,
            )
        }
    }
}

/** One hidden text field drawn as six boxes; accepts digits only, at most six. */
@Composable
private fun CodeField(
    code: String,
    onChange: (String) -> Unit,
) {
    val label = stringResource(R.string.registration_code_label)
    BasicTextField(
        value = code,
        onValueChange = { typed -> onChange(typed.filter(Char::isDigit).take(CODE_LENGTH)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        singleLine = true,
        modifier =
        Modifier
            .testTag(RegistrationTags.CODE_FIELD)
            .semantics { contentDescription = label },
        decorationBox = { innerField ->
            Box {
                Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.codeBoxGap)) {
                    repeat(CODE_LENGTH) { index ->
                        Box(
                            modifier =
                            Modifier
                                .size(width = MsgrDimens.codeBoxWidth, height = MsgrDimens.codeBoxHeight)
                                .border(
                                    width = MsgrDimens.codeBoxBorder,
                                    color = if (index == code.length) MsgrColors.accent else MsgrColors.border,
                                    shape = RoundedCornerShape(MsgrDimens.codeBoxCorner),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = code.getOrNull(index)?.toString().orEmpty(),
                                style = MsgrTypography.mono,
                                color = MsgrColors.text,
                            )
                        }
                    }
                }
                // The real text field stays composed (a 1dp box under the digits) so focus, IME and semantics work.
                Box(modifier = Modifier.size(MsgrDimens.codeBoxBorder)) { innerField() }
            }
        },
    )
}
