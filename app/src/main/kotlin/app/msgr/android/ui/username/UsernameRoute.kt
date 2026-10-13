package app.msgr.android.ui.username

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.BuildConfig
import app.msgr.android.R
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.nav.rememberPrivacySettings
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.settings.PrivacySettings
import app.msgr.core.settings.Settings
import app.msgr.core.username.DefaultUsernameClient
import app.msgr.core.username.UsernameClient
import app.msgr.core.username.UsernameFailure
import app.msgr.core.username.UsernameReservation
import app.msgr.core.username.UsernameResult
import app.msgr.core.username.UsernameRules
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Privacy → Username wired to the server and msgr.db (MSGR-3.9-ANDROID). Save reserves on [io], Confirm
 * confirms (the client re-reserves once on a 410) and records the username in settings only after a 2xx, Delete
 * (after its dialog) calls DELETE and clears the record, so the Privacy row reads "None". The screen is on the
 * ALWAYS-SECURE list: it holds FLAG_SECURE whatever block_screenshots says, because the QR code and link identify
 * the account. Nothing typed is saveable state, and only constant event names are logged.
 */
@Composable
fun UsernameRoute(
    onBack: () -> Unit,
    client: UsernameClient = remember { DefaultUsernameClient(MsgrHttp, MsgrLogger) },
    io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
    publicBaseUrl: String = BuildConfig.MSGR_PUBLIC_BASE_URL,
) {
    SecureWindow()
    val context = LocalContext.current
    val settings = rememberPrivacySettings()
    val privacy by remember(settings) { settings?.privacy ?: flowOf(PrivacySettings.DEFAULTS) }
        .collectAsState(initial = PrivacySettings.DEFAULTS)
    val currentPrivacy by rememberUpdatedState(privacy)
    val currentSettings by rememberUpdatedState(settings)
    val currentOnBack by rememberUpdatedState(onBack)
    val scope = rememberCoroutineScope()
    val controller =
        remember(client, io, clock, publicBaseUrl) {
            UsernameController(
                client = client,
                io = io,
                clock = clock,
                scope = scope,
                context = context,
                deps = ControllerDeps(publicBaseUrl, { currentPrivacy }, { currentSettings }, { currentOnBack() }),
            )
        }

    LaunchedEffect(controller.pending) {
        while (controller.pending != null) {
            controller.now = clock()
            delay(COUNTDOWN_TICK_MS)
        }
    }

    UsernameScreen(state = controller.uiState(controller.notice?.let { stringResource(it) }), actions = controller)
    if (controller.askingDelete) {
        UsernameDeleteDialog(onConfirm = controller::confirmDelete, onDismiss = { controller.askingDelete = false })
    }
}

/** A reservation the user has not confirmed yet, and when it was made (the clock's milliseconds). */
private data class PendingReservation(
    val reservation: UsernameReservation,
    val reservedAtMs: Long,
)

/**
 * What the controller reads from the composition: the link base, the live privacy settings, msgr.db's settings (null
 * while it opens) and Back.
 */
private class ControllerDeps(
    val publicBaseUrl: String,
    val privacy: () -> PrivacySettings,
    val settings: () -> Settings?,
    val onBack: () -> Unit,
)

/** The route's state and its [UsernameActions]; every call runs on [io] and writes state back on the main thread. */
private class UsernameController(
    private val client: UsernameClient,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    private val context: Context,
    private val deps: ControllerDeps,
) : UsernameActions {
    private val privacy: PrivacySettings get() = deps.privacy()

    /** Null until edited: the field then shows the confirmed username's nickname as it loads. */
    var input: String? by mutableStateOf(null)
    var pending: PendingReservation? by mutableStateOf(null)
    var busy: Boolean by mutableStateOf(false)
    var notice: Int? by mutableStateOf(null)
    var askingDelete: Boolean by mutableStateOf(false)
    var now: Long by mutableLongStateOf(clock())

    private val shownInput: String get() = input ?: privacy.username?.let(UsernameRules::nickname).orEmpty()
    private val link: String? get() = privacy.username?.let { UsernameRules.link(deps.publicBaseUrl, it) }

    fun uiState(noticeText: String?): UsernameUiState {
        val reservation = pending
        return UsernameUiState(
            username = privacy.username,
            input = shownInput,
            findByNumber = privacy.findByNumber,
            link = link,
            reserved = reservation?.reservation?.username,
            countdown =
            reservation?.let {
                UsernameRules.countdownLabel(UsernameRules.RESERVATION_TTL_MS - (now - it.reservedAtMs))
            },
            busy = busy,
            notice = noticeText,
        )
    }

    override fun onBack() = deps.onBack()

    override fun onInput(value: String) {
        input = value
        notice = null
    }

    override fun onSave() {
        val nickname = shownInput
        run({ client.reserve(nickname) }) { result ->
            when (result) {
                is UsernameResult.Success -> {
                    MsgrLogger.info(LOG_TAG, "username_reserved")
                    now = clock()
                    pending = PendingReservation(result.value, now)
                }
                is UsernameFailure -> notice = failed(result)
            }
        }
    }

    override fun onConfirm() {
        val settings = deps.settings() ?: return
        val reservation = pending?.reservation ?: return
        run({ client.confirm(reservation) }) { result ->
            when (result) {
                is UsernameResult.Success -> {
                    settings.setUsername(result.value)
                    MsgrLogger.info(LOG_TAG, "username_confirmed")
                    pending = null
                    input = UsernameRules.nickname(result.value)
                }
                is UsernameFailure -> {
                    if (result == UsernameFailure.ReservationExpired) pending = null
                    notice = failed(result)
                }
            }
        }
    }

    override fun onShare() {
        link?.let { context.shareLink(UsernameRules.shareText(it, privacy.numberVisibility)) }
    }

    override fun onCopy() {
        val text = link ?: return
        context.copySensitive(context.getString(R.string.username_copy_label), text)
        // Android 13+ shows its own clipboard confirmation; earlier versions get ours.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) notice = R.string.username_copied
    }

    override fun onDelete() {
        askingDelete = true
    }

    /** The delete dialog's confirm: DELETE /accounts/username, then clear the local record. */
    fun confirmDelete() {
        askingDelete = false
        val settings = deps.settings() ?: return
        run({ client.delete() }) { result ->
            when (result) {
                is UsernameResult.Success -> {
                    settings.setUsername(null)
                    MsgrLogger.info(LOG_TAG, "username_deleted")
                    pending = null
                    input = ""
                }
                is UsernameFailure -> notice = failed(result)
            }
        }
    }

    /** Runs [call] on [io] with the screen busy; [onResult] runs back on the caller's (main) dispatcher. */
    private fun <T> run(
        call: () -> UsernameResult<T>,
        onResult: suspend (UsernameResult<T>) -> Unit,
    ) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                onResult(withContext(io) { call() })
            } finally {
                busy = false
            }
        }
    }
}

/** Logs [failure] by event name only and returns the notice to show for it. */
private fun failed(failure: UsernameFailure): Int {
    MsgrLogger.warn(LOG_TAG, "username_change_failed")
    return when (failure) {
        UsernameFailure.NoDiscriminatorFree -> R.string.username_taken
        UsernameFailure.InvalidNickname -> R.string.username_unavailable
        UsernameFailure.ReservationExpired -> R.string.username_expired
        else -> R.string.username_failed
    }
}

/** The share sheet with [text] as plain text: exactly the link ([UsernameRules.shareText]), never the number. */
private fun Context.shareLink(text: String) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    startActivity(Intent.createChooser(send, null))
}

/**
 * Puts [text] on the clipboard marked sensitive, so Android 13+ keeps it out of the clipboard preview and keyboard
 * suggestions. Older versions ignore the extra.
 */
private fun Context.copySensitive(
    label: String,
    text: String,
) {
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

/**
 * ClipDescription.EXTRA_IS_SENSITIVE's value. The constant is API 33 and minSdk is 26: the literal is what the platform
 * reads, avoids a lint NewApi/InlinedApi error, and older platforms ignore the unknown extra.
 */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

private const val COUNTDOWN_TICK_MS = 1_000L
private const val LOG_TAG = "msgr.username"
