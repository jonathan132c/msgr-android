package app.msgr.android.ui.onboarding

import android.content.Context
import app.msgr.android.contacts.ContactDiscoveryRuntime
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.core.onboarding.UsernameCheck

/** What the username step shows: the typed nickname, where its availability check stands, and a notice. */
data class OnboardingUsernameState(
    val input: String,
    val check: UsernameCheck,
    val busy: Boolean = false,
    val notice: String? = null,
)

/** What the profile step shows: the typed name, whether a publish is in flight, and a notice. */
data class OnboardingProfileState(
    val name: String,
    val busy: Boolean = false,
    val notice: String? = null,
)

/** What the find-contacts step shows: whether finishing is in flight, and a notice (a denied permission). */
data class OnboardingContactsState(
    val busy: Boolean = false,
    val notice: String? = null,
)

/** The flow's side effects beyond the username client (MSGR-3.17-ANDROID); production defaults, replaced by tests. */
class OnboardingEffects(
    /** Starts the paced contact-discovery run once READ_CONTACTS is granted. */
    val startDiscovery: (Context) -> Unit = ContactDiscoveryRuntime::start,
    /** Publishes the typed display name; true once the server accepted it. */
    val publishName: suspend (Context, String) -> Boolean = { context, name -> publishProfileName(context, name) },
    /** Records that onboarding finished (msgr.device), so the next launch goes straight to the main screen. */
    val markComplete: (Context) -> Unit = { DeviceCredentialStore.get(it).markOnboardingComplete() },
)
