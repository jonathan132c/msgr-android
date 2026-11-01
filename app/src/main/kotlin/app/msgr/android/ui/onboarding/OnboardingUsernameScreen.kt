package app.msgr.android.ui.onboarding

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.onboarding.OnboardingRules
import app.msgr.core.onboarding.OnboardingStep
import app.msgr.core.onboarding.UsernameCheck
import app.msgr.core.username.UsernameRules

/**
 * Onboarding step 1 (MSGR-3.17-ANDROID): choose a username. Pure — renders [state] and reports edits and Next. Next is
 * enabled only while [OnboardingRules.nextEnabled] says the typed username is confirmed available; there is no Skip.
 * The field and chip use the Username screen's tokens; the availability line says checking / available / unavailable.
 */
@Composable
fun OnboardingUsernameScreen(
    state: OnboardingUsernameState,
    onInput: (String) -> Unit,
    onNext: () -> Unit,
) {
    val label = stringResource(R.string.username_field_label)
    OnboardingStepLayout(
        header =
        StepHeader(
            step = OnboardingStep.Username,
            rootTag = OnboardingTags.USERNAME_STEP,
            title = stringResource(R.string.onboarding_username_title),
            intro = stringResource(R.string.onboarding_username_intro),
        ),
        footer =
        StepFooter(
            primaryLabel = stringResource(R.string.onboarding_next),
            primaryEnabled = OnboardingRules.nextEnabled(state.check, state.busy),
            primaryTag = OnboardingTags.NEXT,
            onPrimary = onNext,
            onSkip = null,
        ),
    ) {
        OnboardingField(
            value = state.input,
            onValueChange = onInput,
            spec =
            FieldSpec(
                label = label,
                tag = OnboardingTags.USERNAME_FIELD,
                textStyle = MsgrTypography.monoField,
                keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
            ),
        ) {
            Text(
                text = chip(state.check),
                style = MsgrTypography.monoField,
                color = MsgrColors.accent,
                modifier = Modifier.testTag(OnboardingTags.USERNAME_CHIP),
            )
        }
        Text(
            text = stringResource(R.string.username_helper),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
        )
        Status(state.check)
        state.notice?.let { OnboardingNotice(it) }
    }
}

/** ".NN" of the reserved username once a check found one, else the Username screen's ".--". */
@Composable
private fun chip(check: UsernameCheck): String = when (check) {
    is UsernameCheck.Available -> "." + UsernameRules.discriminator(check.reservation.username)
    else -> stringResource(R.string.username_discriminator_none)
}

/** The availability line; nothing while the field is empty. */
@Composable
private fun Status(check: UsernameCheck) {
    val (text, color) =
        when (check) {
            UsernameCheck.Empty -> return
            UsernameCheck.Invalid -> stringResource(R.string.username_invalid) to MsgrColors.warn
            is UsernameCheck.Checking -> stringResource(R.string.onboarding_username_checking) to MsgrColors.muted
            is UsernameCheck.Available ->
                stringResource(R.string.onboarding_username_available, check.reservation.username) to MsgrColors.accent
            UsernameCheck.Unavailable -> stringResource(R.string.onboarding_username_unavailable) to MsgrColors.warn
            UsernameCheck.Failed -> stringResource(R.string.onboarding_username_check_failed) to MsgrColors.warn
        }
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = color,
        modifier =
        Modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(OnboardingTags.USERNAME_STATUS),
    )
}
