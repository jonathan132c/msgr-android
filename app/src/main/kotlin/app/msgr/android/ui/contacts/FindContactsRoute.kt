package app.msgr.android.ui.contacts

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import app.msgr.android.contacts.ContactDiscoveryRuntime
import app.msgr.android.contacts.ContactsReader
import app.msgr.android.contacts.DiscoveryState
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.discovery.DiscoveryDecision
import app.msgr.core.discovery.DiscoveryPrompt
import app.msgr.core.discovery.DiscoveryTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Asks for READ_CONTACTS and reports the answer: what [FindContactsRoute] launches. The default is the system dialog;
 * tests pass a fake that counts requests.
 */
typealias ContactsPermissionRequester = @Composable (onResult: (granted: Boolean) -> Unit) -> () -> Unit

/** The system READ_CONTACTS dialog, launched only when the returned function is called. */
val SystemContactsPermission: ContactsPermissionRequester = { onResult ->
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)
    remember(launcher) { { launcher.launch(Manifest.permission.READ_CONTACTS) } }
}

/**
 * Whether READ_CONTACTS, just denied, is now denied for good — the system will auto-deny another request without
 * showing a dialog ("Don't ask again", or a second denial on Android 11+). Read only right after a denial: there,
 * Android no longer offering a rationale means it will not ask again (MSGR-11.24-ANDROID).
 */
fun contactsPermanentlyDenied(context: Context): Boolean {
    val activity = context.findActivity() ?: return false
    return !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_CONTACTS)
}

/**
 * Opens this app's page in system Settings, where a permanently denied permission can still be granted. A device with
 * no such page is logged as an event, never a crash (shared with the camera's Open Settings, MSGR-31.3).
 */
fun openAppSettings(context: Context) {
    val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        MsgrLogger.warn("msgr.settings", "app_settings_unavailable")
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Find contacts wired to the permission, the process-wide discovery run and msgr.db (MSGR-2.8-ANDROID AC4).
 * READ_CONTACTS is requested ONLY here, in context: once when the user opens the screen without it ([DiscoveryPrompt]),
 * never on a recomposition or a rotation (the request is remembered across both), and again only when they tap "Allow
 * access". A denial leaves the app working without discovery; once Android will no longer ask ([permanentlyDenied],
 * MSGR-11.24-ANDROID), the screen offers "Open settings" instead of a request the system would auto-deny. With the
 * permission the run starts on [ContactDiscoveryRuntime]'s own scope, so leaving the screen does not cancel it;
 * re-entering the screen (a rotation, or coming back to it) shows a run in progress or a result from the last
 * [DISCOVERY_REUSE_MS] instead of starting another ([startsOnOpen]), so the address book is not looked up again;
 * "Try again" after a failed or partial run starts one at once. A tapped match opens (or creates) the direct
 * conversation. The screen lists phone numbers, so it is always FLAG_SECURE.
 */
// detekt LongParameterList: the defaults are production; tests replace the permission, the run and the state.
@Suppress("LongParameterList")
@Composable
fun FindContactsRoute(
    onBack: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    granted: (Context) -> Boolean = ContactsReader::granted,
    startDiscovery: (Context) -> Unit = ContactDiscoveryRuntime::start,
    discovery: StateFlow<DiscoveryState> = ContactDiscoveryRuntime.state,
    requestPermission: ContactsPermissionRequester = SystemContactsPermission,
    now: () -> Long = System::currentTimeMillis,
    permanentlyDenied: (Context) -> Boolean = ::contactsPermanentlyDenied,
    openSettings: (Context) -> Unit = ::openAppSettings,
) {
    SecureWindow()
    val context = LocalContext.current
    val conversations = rememberConversationDao()
    val scope = rememberCoroutineScope()
    var permission by remember { mutableStateOf(granted(context)) }
    // Saveable: a rotation re-runs the open effect, which must not ask a second time.
    var asked by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var deniedForGood by rememberSaveable { mutableStateOf(false) }
    val currentStart by rememberUpdatedState(startDiscovery)
    val request =
        requestPermission { ok ->
            permission = ok
            denied = !ok
            deniedForGood = !ok && permanentlyDenied(context)
            if (ok) currentStart(context)
        }
    LaunchedEffect(Unit) {
        when (DiscoveryPrompt.decide(DiscoveryTrigger.UserOpenedFindContacts, permission)) {
            DiscoveryDecision.Run -> if (startsOnOpen(discovery.value, now())) currentStart(context)
            DiscoveryDecision.RequestPermission ->
                if (!asked) {
                    asked = true
                    request()
                }
            DiscoveryDecision.Skip -> Unit
        }
    }
    val run by discovery.collectAsState()
    val actions =
        object : FindContactsActions {
            override fun onBack() = onBack()

            override fun onAllowAccess() = request()

            override fun onOpenSettings() = openSettings(context)

            override fun onRetry() = currentStart(context)

            override fun onOpen(aci: String) {
                val dao = conversations ?: return
                // Main.immediate: NavController must only be touched on the main thread.
                scope.launch(Dispatchers.Main.immediate) { onOpenConversation(dao.createOrOpenDirect(aci)) }
            }
        }
    FindContactsScreen(state = uiState(permission, denied, run, deniedForGood), actions = actions)
}

/** How long a finished run is shown again on re-entering Find contacts before opening it starts a new one (1 h). */
internal const val DISCOVERY_REUSE_MS = 60L * 60L * 1000L

/**
 * Whether opening Find contacts (with the permission) starts a run: not while one is running, and not when one
 * finished within [DISCOVERY_REUSE_MS] of [now] — a rotation re-enters the route, and each run spends the server's
 * lookup budget.
 * A failed run, or none yet, starts one.
 */
internal fun startsOnOpen(
    run: DiscoveryState,
    now: Long,
): Boolean = when (run) {
    DiscoveryState.Idle, DiscoveryState.Failed -> true
    is DiscoveryState.Running -> false
    is DiscoveryState.Done -> now - run.finishedAt >= DISCOVERY_REUSE_MS
}

/**
 * The screen state: the permission question first, then the run. A match is titled the way msgr.db titles the contact
 * ([DiscoveryState.Done.titles]: name, username, address-book name, then number), with the number beneath when they
 * differ.
 */
internal fun uiState(
    permission: Boolean,
    denied: Boolean,
    run: DiscoveryState,
    deniedForGood: Boolean = false,
): FindContactsUi = when {
    !permission && denied && deniedForGood -> FindContactsUi.DeniedForGood
    !permission && denied -> FindContactsUi.Denied
    !permission -> FindContactsUi.Asking
    else ->
        when (run) {
            DiscoveryState.Idle -> FindContactsUi.Running(0, 0)
            is DiscoveryState.Running -> FindContactsUi.Running(run.done, run.total)
            is DiscoveryState.Done ->
                FindContactsUi.Done(
                    run.matches.map { FindContactsMatch(it.aci, run.titles[it.aci] ?: it.e164, it.e164) },
                    run.complete,
                )
            DiscoveryState.Failed -> FindContactsUi.Failed
        }
}
