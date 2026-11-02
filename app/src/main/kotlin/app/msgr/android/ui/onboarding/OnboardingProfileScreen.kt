package app.msgr.android.ui.onboarding

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.onboarding.OnboardingStep

/**
 * Onboarding step 2 (MSGR-3.17-ANDROID): profile setup — a display name, published encrypted like Settings → Profile.
 * Pure. Next is enabled once a name is typed; Skip moves on with no profile request at all.
 */
@Composable
fun OnboardingProfileScreen(
    state: OnboardingProfileState,
    onName: (String) -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
) {
    OnboardingStepLayout(
        header =
        StepHeader(
            step = OnboardingStep.Profile,
            rootTag = OnboardingTags.PROFILE_STEP,
            title = stringResource(R.string.onboarding_profile_title),
            intro = stringResource(R.string.onboarding_profile_intro),
        ),
        footer =
        StepFooter(
            primaryLabel = stringResource(R.string.onboarding_next),
            primaryEnabled = !state.busy && state.name.isNotBlank(),
            primaryTag = OnboardingTags.NEXT,
            onPrimary = onNext,
            onSkip = onSkip.takeUnless { state.busy },
        ),
    ) {
        OnboardingField(
            value = state.name,
            onValueChange = onName,
            spec =
            FieldSpec(
                label = stringResource(R.string.onboarding_profile_name_label),
                tag = OnboardingTags.PROFILE_NAME_FIELD,
                textStyle = MsgrTypography.body,
                keyboardOptions =
                KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            ),
        )
        state.notice?.let { OnboardingNotice(it) }
    }
}
