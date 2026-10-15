package app.msgr.android.ui.backups

import android.content.Context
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
import app.msgr.android.messaging.BackupRuntime
import app.msgr.android.ui.nav.rememberPrivacySettings
import app.msgr.android.ui.privacy.backupDate
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.backup.BackupResult
import app.msgr.core.backup.BackupTier
import app.msgr.core.backup.RecoveryKey
import app.msgr.core.settings.PrivacySettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/**
 * Settings → Privacy → Secure backups wired up (MSGR-9.2-ANDROID). Always FLAG_SECURE ([SecureWindow]): the screen
 * shows the recovery key. The key is generated here, held only in memory until "Turn on backups" stores its one copy
 * in msgr.device ([BackupRuntime.turnOn]); Copy puts it on the clipboard marked sensitive and clears it after
 * [CLIP_CLEAR_MS] on the runtime's own scope (leaving the screen does not cancel the clear); Password manager is the
 * share sheet; Print is a PrintManager job of the key page. Backups on shows the last backup and "Turn off backups"
 * ([BackupRuntime.turnOff]: DELETE /backups, cancel the daily work, wipe the key).
 *
 * [newKey], [turnOn] and [turnOff] are test seams with production defaults.
 */
// detekt LongParameterList: the destination's navigation callback plus defaulted test seams.
@Suppress("LongParameterList")
@Composable
fun BackupsRoute(
    onBack: () -> Unit,
    newKey: () -> RecoveryKey = { RecoveryKey.generate() },
    turnOn: suspend (Context, RecoveryKey, BackupTier) -> BackupResult<Unit> = BackupRuntime::turnOn,
    turnOff: suspend (Context) -> BackupResult<Unit> = BackupRuntime::turnOff,
) {
    SecureWindow()
    val context = LocalContext.current
    val settings = rememberPrivacySettings()
    val privacy by remember(settings) { settings?.privacy ?: emptyFlow() }
        .collectAsState(initial = null as PrivacySettings?)
    // Not saveable on purpose: a saved-state Bundle can outlive the process; the key must not.
    var key by remember { mutableStateOf(newKey()) }
    var step by remember { mutableStateOf<BackupsStep?>(null) }
    var chosenTier by remember { mutableStateOf(BackupTier.Free) }
    var acknowledged by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val clipLabel = stringResource(R.string.backups_copy_label)
    val printJob = stringResource(R.string.backups_print_job)
    val printTitle = stringResource(R.string.backups_title)
    val copied = R.string.backups_copied
    val shown = shownStep(step, privacy)

    val actions =
        object : BackupsActions {
            override fun onBack() = onBack()

            override fun onTier(tier: BackupTier) {
                chosenTier = tier
            }

            override fun onContinue() {
                step = continueStep(privacy) ?: return
            }

            override fun onCopy() {
                context.copySensitive(clipLabel, key.display)
                notice = copied
                val app = context.applicationContext
                BackupRuntime.scope.launch {
                    delay(CLIP_CLEAR_MS)
                    app.clearSensitive(clipLabel)
                }
            }

            override fun onPasswordManager() = context.shareKey(key.display)

            override fun onPrint() {
                val lines = key.groups.chunked(GROUPS).map { it.joinToString(" ") }
                context.printKey(printJob, printTitle, lines)
            }

            override fun onAcknowledge(checked: Boolean) {
                acknowledged = checked
            }

            override fun onTurnOn() {
                if (busy || !acknowledged || privacy == null) return
                busy = true
                notice = null
                scope.launch {
                    val result = turnOn(context.applicationContext, key, chosenTier)
                    busy = false
                    if (result is BackupResult.Success) step = BackupsStep.On else notice = R.string.backups_failed
                }
            }

            override fun onTurnOff() {
                if (busy) return
                busy = true
                notice = null
                scope.launch {
                    val result = turnOff(context.applicationContext)
                    busy = false
                    if (result is BackupResult.Success) {
                        key = newKey()
                        acknowledged = false
                        step = BackupsStep.Tier
                    } else {
                        notice = R.string.backups_failed
                    }
                }
            }
        }

    BackupsScreen(
        state =
        BackupsUiState(
            step = shown,
            keyGroups = key.groups,
            tier = if (shown == BackupsStep.On) BackupTier.fromWire(privacy?.backupTier) ?: chosenTier else chosenTier,
            acknowledged = acknowledged,
            busy = busy,
            lastBackup = privacy?.lastBackupAt?.let(::backupDate),
            notice = notice?.let { stringResource(it) },
        ),
        actions = actions,
    )
}

/**
 * Which step shows: a step the user moved to, else what msgr.db says. Null [privacy] means not read yet (or the
 * database could not open), never "backups off" — so it is [BackupsStep.Loading], which offers no Continue: reaching
 * the key step from there would let "Turn on backups" overwrite the stored recovery key of backups already on.
 */
internal fun shownStep(
    step: BackupsStep?,
    privacy: PrivacySettings?,
): BackupsStep = step ?: when {
    privacy == null -> BackupsStep.Loading
    privacy.backupsOn -> BackupsStep.On
    else -> BackupsStep.Tier
}

/** Where step 1's Continue goes: the key step, or nowhere (null) while the settings are unread. */
internal fun continueStep(privacy: PrivacySettings?): BackupsStep? = if (privacy == null) null else BackupsStep.Key

/** How long the copied key stays on the clipboard. */
internal const val CLIP_CLEAR_MS = 60_000L

/** Groups per printed line. */
private const val GROUPS = 4
