package app.msgr.android.ui.privacy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.LinkedDevices
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.net.MsgrHttp
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.nav.rememberPrivacySettings
import app.msgr.core.devices.DeviceListFormat
import app.msgr.core.discovery.DefaultDiscoveryClient
import app.msgr.core.discovery.DiscoverabilityResult
import app.msgr.core.discovery.DiscoverabilitySync
import app.msgr.core.discovery.DiscoveryClient
import app.msgr.core.registration.DefaultRegistrationLockClient
import app.msgr.core.registration.RegistrationLockClient
import app.msgr.core.registration.RegistrationLockResult
import app.msgr.core.settings.FindByNumber
import app.msgr.core.settings.NumberVisibility
import app.msgr.core.settings.PrivacySettings
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Settings → Privacy wired to msgr.db's [Settings] (MSGR-3.8-ANDROID). Each switch writes through Settings; App lock
 * flips only after a successful device prompt (a failed or cancelled one writes nothing); the Registration lock PIN
 * row calls PUT or DELETE /accounts/registration-lock on [io] and records On/Off only after a 2xx. The Username row
 * shows the locally recorded username (MSGR-3.9-ANDROID) and [onOpenUsername] opens its screen. "Who can find me by
 * number" (MSGR-2.8-ANDROID) calls PUT /accounts/discoverability {byNumber} through [discoveryClient] first and stores
 * the choice only after the server accepted it, so the row never shows a value the server does not hold. Blocked
 * users (MSGR-5.6-ANDROID) counts the blocked conversations in msgr.db and [onOpenBlockedUsers] opens their list. The
 * Default timer row opens [onOpenDefaultTimer] (MSGR-5.2-ANDROID), the Timer screen over default_timer_s. Secure
 * backups (MSGR-9.2-ANDROID) shows backup_tier / last_backup_at from the settings table and opens [onOpenBackups].
 * Linked devices (MSGR-7.2-ANDROID) shows "N of 5" from LinkedDevices' last GET /devices and opens
 * [onOpenLinkedDevices]. Turning notification previews off also redacts the message notifications already shown
 * (MSGR-11.39-ANDROID).
 */
// detekt LongParameterList: the destination's navigation callbacks plus defaulted test seams (clients, dispatcher).
@Suppress("LongParameterList")
@Composable
fun PrivacyRoute(
    onBack: () -> Unit,
    onOpenUsername: () -> Unit,
    onOpenBlockedUsers: () -> Unit = {},
    onOpenDefaultTimer: () -> Unit = {},
    onOpenBackups: () -> Unit = {},
    onOpenLinkedDevices: () -> Unit = {},
    lockClient: RegistrationLockClient = remember { DefaultRegistrationLockClient(MsgrHttp) },
    io: CoroutineDispatcher = Dispatchers.IO,
    discoveryClient: DiscoveryClient = remember { DefaultDiscoveryClient(MsgrHttp) },
) {
    val context = LocalContext.current
    val settings = rememberPrivacySettings()
    // Null until msgr.db's settings have been read; until then the screen shows defaults with its rows disabled.
    val loaded by remember(settings) { settings?.privacy ?: emptyFlow() }
        .collectAsState(initial = null as PrivacySettings?)
    val state = loaded ?: PrivacySettings.DEFAULTS
    val conversations = rememberConversationDao()
    val blockedCount by remember(conversations) {
        conversations?.conversations?.map { rows -> rows.count { it.blocked } } ?: emptyFlow()
    }.collectAsState(initial = 0)
    val linkedDevices by LinkedDevices.devices.collectAsState()
    var notice by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var askingPin by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val promptTitle = stringResource(R.string.privacy_app_lock_prompt)

    // One server round trip at a time: [change] runs against the loaded settings and returns the notice to show.
    val serverChange: (suspend (Settings) -> Int?) -> Unit = { change ->
        val target = settings
        if (target != null && !busy) {
            busy = true
            notice = null
            scope.launch {
                notice = change(target)
                busy = false
            }
        }
    }
    val registrationLock: (on: Boolean, pin: String?) -> Unit = { on, pin ->
        serverChange { changeRegistrationLock(lockClient, io, it, on, pin) }
    }

    val actions =
        object : PrivacyActions {
            override fun onBack() = onBack()

            override fun onNumberVisibility(value: NumberVisibility) = write(settings, scope) {
                setNumberVisibility(value)
            }

            override fun onFindByNumber(value: FindByNumber) = serverChange {
                changeDiscoverability(DiscoverabilitySync(discoveryClient, it, io), value)
            }

            override fun onReadReceipts(on: Boolean) = write(settings, scope) { setReadReceipts(on) }

            override fun onTypingIndicators(on: Boolean) = write(settings, scope) { setTypingIndicators(on) }

            override fun onNotificationPreviews(on: Boolean) = write(settings, scope) {
                setNotificationPreviews(on)
                // MSGR-11.39-ANDROID: the setting is read only when a notification posts, so redact those already in
                // the shade — after the write, so a message posting meanwhile already reads previews off.
                if (!on) MessageNotifier.redactShown(context.applicationContext)
            }

            override fun onLinkPreviews(on: Boolean) = write(settings, scope) { setLinkPreviews(on) }

            // MSGR-20.4-ANDROID: the write's flow emission is what the in-app tones follow (MessageSounds.follow).
            override fun onInAppSounds(on: Boolean) = write(settings, scope) { setInAppSounds(on) }

            // MSGR-23.2-ANDROID: the write first, then, when off, every stored story and its file is deleted (the
            // explicit path, not the 24 h timer). MSGR-11.156-ANDROID: the receive gate reads a FOLLOWER of this write
            // that catches up later, so a story drained after this clear but before the follower reads off — or one
            // that passed the gate just before the flip — could still be stored. [StoryExpiryRunner.switched] clears
            // once more after the follower reads off (and a newer tap supersedes it); StoryReceiver re-checks the
            // switch after each insert for whatever lands after that second clear.
            override fun onStories(on: Boolean) {
                if (settings != null) StoryExpiryRunner.switched(context.applicationContext, on)
                write(settings, scope) {
                    setStories(on)
                    if (!on) StoryExpiryRunner.clear(context.applicationContext)
                }
            }

            override fun onBlockScreenshots(on: Boolean) = write(settings, scope) { setBlockScreenshots(on) }

            override fun onAlwaysRelayCalls(on: Boolean) = write(settings, scope) { setAlwaysRelayCalls(on) }

            override fun onAppLock(on: Boolean) {
                val activity = context.findFragmentActivity()
                if (activity == null || !AppLockController.authenticator.isAvailable(activity)) {
                    notice = R.string.privacy_auth_unavailable
                    return
                }
                notice = null
                // Turning app lock on OR off needs the owner: the setting is written only after a successful prompt.
                AppLockController.authenticate(activity, promptTitle) { ok ->
                    if (ok) write(settings, scope) { setAppLock(on) }
                }
            }

            override fun onRegistrationLock() {
                if (state.registrationLock) registrationLock(false, null) else askingPin = true
            }

            override fun onUsername() = onOpenUsername()

            override fun onBlockedUsers() = onOpenBlockedUsers()

            override fun onDefaultTimer() = onOpenDefaultTimer()

            override fun onBackups() = onOpenBackups()

            override fun onLinkedDevices() = onOpenLinkedDevices()
        }

    PrivacyScreen(
        state = state,
        extras =
        PrivacyExtras(
            username = state.username,
            notice = notice?.let { stringResource(it) },
            busy = busy,
            ready = loaded != null,
            blockedCount = blockedCount,
            // MSGR-7.2-ANDROID: the last GET /devices count (this phone alone until one arrives), by the same rule as
            // the Linked devices title (MSGR-11.31).
            linkedDevices = linkedDevices?.let(DeviceListFormat::count) ?: 1,
            backupsOn = state.backupsOn,
            lastBackupLabel = state.lastBackupAt?.let(::backupDate),
        ),
        actions = actions,
    )
    if (askingPin) {
        RegistrationLockPinDialog(
            onConfirm = { pin ->
                askingPin = false
                registrationLock(true, pin)
            },
            onDismiss = { askingPin = false },
        )
    }
}

/** Applies registration lock [on] (with [pin] when turning it on) on the server, then locally; the failure notice. */
private suspend fun changeRegistrationLock(
    client: RegistrationLockClient,
    io: CoroutineDispatcher,
    settings: Settings,
    on: Boolean,
    pin: String?,
): Int? {
    val result = withContext(io) { if (pin != null) client.setPin(pin) else client.clear() }
    if (result == RegistrationLockResult.Success) {
        settings.setRegistrationLock(on)
        return null
    }
    MsgrLogger.warn(LOG_TAG, "registration_lock_change_failed")
    return R.string.privacy_registration_lock_failed
}

/** Applies find_by_number [value] on the server, then locally; the notice to show when that failed. */
private suspend fun changeDiscoverability(
    sync: DiscoverabilitySync,
    value: FindByNumber,
): Int? {
    if (sync.change(value) !is DiscoverabilityResult.Failed) return null
    MsgrLogger.warn(LOG_TAG, "discoverability_change_failed")
    return R.string.privacy_find_by_number_failed
}

private fun write(
    settings: Settings?,
    scope: CoroutineScope,
    block: suspend Settings.() -> Unit,
) {
    val target = settings ?: return
    scope.launch { target.block() }
}

/** The last backup's date in the device's locale ("14 Oct 2026"), for the Secure backups row (MSGR-9.2-ANDROID). */
internal fun backupDate(at: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))

private const val LOG_TAG = "msgr.privacy"
