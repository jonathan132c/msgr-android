package app.msgr.android.ui.onboarding

/** Test tags for the onboarding flow (MSGR-3.17-ANDROID); instrumented tests find the steps and controls by these. */
object OnboardingTags {
    /** The gate's blank surface while it reads whether this launch onboards. */
    const val PENDING = "onboarding_pending"

    /** The username step's root. */
    const val USERNAME_STEP = "onboarding_username_step"

    /** The username step's nickname field. */
    const val USERNAME_FIELD = "onboarding_username_field"

    /** The username step's ".NN" chip (".--" until a check reserved one). */
    const val USERNAME_CHIP = "onboarding_username_chip"

    /** The username step's availability line: checking, available, unavailable or could-not-check. */
    const val USERNAME_STATUS = "onboarding_username_status"

    /** The profile step's root. */
    const val PROFILE_STEP = "onboarding_profile_step"

    /** The profile step's name field. */
    const val PROFILE_NAME_FIELD = "onboarding_profile_name"

    /** The find-contacts step's root. */
    const val CONTACTS_STEP = "onboarding_contacts_step"

    /** The find-contacts step's "Find contacts" (the only READ_CONTACTS request in onboarding). */
    const val CONTACTS_FIND = "onboarding_contacts_find"

    /** Every step's primary button (Next on username/profile). */
    const val NEXT = "onboarding_next"

    /** Skip on the profile and find-contacts steps; never on the username step. */
    const val SKIP = "onboarding_skip"

    /** A step's notice line (a failed confirm/publish, a denied permission). */
    const val NOTICE = "onboarding_notice"
}
