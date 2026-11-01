package app.msgr.android.ui.onboarding

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.contacts.ContactsPermissionRequester
import app.msgr.android.ui.contacts.SystemContactsPermission
import app.msgr.android.ui.nav.rememberPrivacySettings
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.onboarding.OnboardingRules
import app.msgr.core.onboarding.OnboardingStep
import app.msgr.core.onboarding.UsernameCheck
import app.msgr.core.profile.AvatarChange
import app.msgr.core.profile.PublishResult
import app.msgr.core.settings.Settings
import app.msgr.core.username.DefaultUsernameClient
import app.msgr.core.username.UsernameClient
import app.msgr.core.username.UsernameFailure
import app.msgr.core.username.UsernameResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The post-registration onboarding flow (MSGR-3.17-ANDROID): username → profile → find contacts, in that order.
 *
 * Username: each edit restarts the availability check ([OnboardingRules.onInput]); once the field has settled for
 * [CHECK_DEBOUNCE_MS] it reserves the nickname on [io] (the server has no read-only availability route, so a
 * successful reserve IS "available"). Next confirms exactly that reservation and records the username in msgr.db's
 * settings only after a 2xx, then moves on. There is no Skip.
 *
 * Profile: Next publishes the typed name through the messaging runtime's ProfilePublisher (encrypted, no number);
 * Skip sends nothing. Find contacts: "Find contacts" asks READ_CONTACTS ([requestPermission], the only ask here) and,
 * when granted, starts the paced discovery run in its own process scope, then completes; Skip completes without
 * asking. Completing records [OnboardingEffects.markComplete] before [onComplete] hands control to the main screen.
 *
 * The whole flow holds FLAG_SECURE: it shows the account's username and typed identity data. Nothing typed is saveable
 * state; only constant event names are logged.
 */
@Composable
fun OnboardingRoute(
    onComplete: () -> Unit,
    client: UsernameClient = remember { DefaultUsernameClient(MsgrHttp, MsgrLogger) },
    io: CoroutineDispatcher = Dispatchers.IO,
    requestPermission: ContactsPermissionRequester = SystemContactsPermission,
    effects: OnboardingEffects = remember { OnboardingEffects() },
) {
    SecureWindow()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = rememberPrivacySettings()
    val currentSettings by rememberUpdatedState(settings)
    val currentOnComplete by rememberUpdatedState(onComplete)
    val step = rememberSaveable { mutableStateOf(OnboardingRules.FIRST) }
    val controller =
        remember(client, io, effects) {
            OnboardingController(
                client = client,
                io = io,
                scope = scope,
                context = context,
                effects = effects,
                step = step,
                settings = { currentSettings },
                onComplete = { currentOnComplete() },
            )
        }

    // The availability check: restarted (and the previous one cancelled) by every change of the check state.
    LaunchedEffect(controller.check) { controller.runCheck(CHECK_DEBOUNCE_MS) }

    val findContacts = requestPermission(controller::onPermission)
    val notice = controller.notice?.let { stringResource(it) }
    when (step.value) {
        OnboardingStep.Username ->
            OnboardingUsernameScreen(
                state = OnboardingUsernameState(controller.input, controller.check, controller.busy, notice),
                onInput = controller::onInput,
                onNext = controller::confirmUsername,
            )
        OnboardingStep.Profile ->
            OnboardingProfileScreen(
                state = OnboardingProfileState(controller.name, controller.busy, notice),
                onName = controller::onName,
                onNext = controller::publishProfile,
                onSkip = controller::skipProfile,
            )
        OnboardingStep.Contacts ->
            OnboardingContactsScreen(
                state = OnboardingContactsState(controller.busy, notice),
                onFind = findContacts,
                onSkip = controller::finish,
            )
    }
}

/** The flow's state and actions; every call runs on [io] and writes state back on the main thread. */
// detekt LongParameterList: what the route hands over from the composition (seams, step state, live settings).
@Suppress("LongParameterList")
private class OnboardingController(
    private val client: UsernameClient,
    private val io: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val context: Context,
    private val effects: OnboardingEffects,
    private val step: MutableState<OnboardingStep>,
    private val settings: () -> Settings?,
    private val onComplete: () -> Unit,
) {
    var input: String by mutableStateOf("")
    var check: UsernameCheck by mutableStateOf(UsernameCheck.Empty)
    var name: String by mutableStateOf("")
    var busy: Boolean by mutableStateOf(false)
    var notice: Int? by mutableStateOf(null)

    fun onInput(value: String) {
        input = value
        notice = null
        check = OnboardingRules.onInput(value)
    }

    /** Waits [debounceMs] of an unchanged field, then reserves; a later edit cancels this run (LaunchedEffect key). */
    suspend fun runCheck(debounceMs: Long) {
        val checking = check as? UsernameCheck.Checking ?: return
        delay(debounceMs)
        val result = withContext(io) { client.reserve(checking.nickname) }
        if (result is UsernameFailure) MsgrLogger.info(LOG_TAG, "onboarding_username_unavailable")
        check = OnboardingRules.onReserved(check, checking.nickname, result)
    }

    fun confirmUsername() {
        val available = check as? UsernameCheck.Available
        val target = settings()
        if (available == null || target == null || busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                when (val result = withContext(io) { client.confirm(available.reservation) }) {
                    is UsernameResult.Success -> {
                        target.setUsername(result.value)
                        MsgrLogger.info(LOG_TAG, "onboarding_username_confirmed")
                        advanceFrom(OnboardingStep.Username)
                    }
                    is UsernameFailure -> {
                        MsgrLogger.warn(LOG_TAG, "onboarding_username_confirm_failed")
                        check = OnboardingRules.onConfirmFailed(check, result)
                        notice = R.string.onboarding_username_confirm_failed
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    fun onName(value: String) {
        name = value
        notice = null
    }

    fun publishProfile() {
        if (busy || name.isBlank()) return
        busy = true
        notice = null
        val typed = name.trim()
        scope.launch {
            try {
                if (effects.publishName(context, typed)) {
                    advanceFrom(OnboardingStep.Profile)
                } else {
                    notice = R.string.onboarding_profile_failed
                }
            } finally {
                busy = false
            }
        }
    }

    fun skipProfile() {
        if (busy) return
        notice = null
        advanceFrom(OnboardingStep.Profile)
    }

    /** The READ_CONTACTS answer to "Find contacts": granted starts discovery and completes; denied says so. */
    fun onPermission(granted: Boolean) {
        if (granted) {
            effects.startDiscovery(context)
            finish()
        } else {
            notice = R.string.onboarding_contacts_denied
        }
    }

    /** Completes onboarding: the flag first (committed), then the main screen. */
    fun finish() {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                withContext(io) { effects.markComplete(context) }
                MsgrLogger.info(LOG_TAG, "onboarding_completed")
                onComplete()
            } finally {
                busy = false
            }
        }
    }

    private fun advanceFrom(from: OnboardingStep) {
        OnboardingRules.next(from)?.let { step.value = it }
    }
}

/** Publishes [name] (no about, no photo change) as this account's encrypted profile; true once the server took it. */
internal suspend fun publishProfileName(
    context: Context,
    name: String,
    io: CoroutineDispatcher = Dispatchers.IO,
): Boolean = try {
    val runtime = Messaging.get(context)
    val result = runtime?.let { withContext(io) { it.profiles.publish(name, "", AvatarChange.Keep) } }
    if (result != PublishResult.Published) MsgrLogger.warn(LOG_TAG, "onboarding_profile_refused")
    result == PublishResult.Published
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: SQLCipher, Keystore or I/O; shown as a notice, never thrown at the screen.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "onboarding_profile_failed", e)
    false
}

/** How long the username field must be unchanged before its availability is checked (one reserve per pause). */
internal const val CHECK_DEBOUNCE_MS = 400L

private const val LOG_TAG = "msgr.onboarding"
