package app.msgr.android.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.core.onboarding.OnboardingStep

/**
 * Onboarding step 3 (MSGR-3.17-ANDROID): find contacts. Pure. "Find contacts" is the explicit action that asks for
 * READ_CONTACTS (MSGR-2.8's rule: never at launch, never from Skip); Skip completes onboarding without asking.
 */
@Composable
fun OnboardingContactsScreen(
    state: OnboardingContactsState,
    onFind: () -> Unit,
    onSkip: () -> Unit,
) {
    OnboardingStepLayout(
        header =
        StepHeader(
            step = OnboardingStep.Contacts,
            rootTag = OnboardingTags.CONTACTS_STEP,
            title = stringResource(R.string.onboarding_contacts_title),
            intro = stringResource(R.string.onboarding_contacts_intro),
        ),
        footer =
        StepFooter(
            primaryLabel = stringResource(R.string.onboarding_contacts_find),
            primaryEnabled = !state.busy,
            primaryTag = OnboardingTags.CONTACTS_FIND,
            onPrimary = onFind,
            onSkip = onSkip.takeUnless { state.busy },
        ),
    ) {
        state.notice?.let { OnboardingNotice(it) }
    }
}
