package app.msgr.android.ui.restore

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.messaging.BackupRuntime
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.backup.BackupFailure
import app.msgr.core.backup.BackupResult
import app.msgr.core.backup.RecoveryKey
import app.msgr.core.backup.RestoreReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restore on a fresh install (MSGR-9.2-ANDROID), between registration's success and the chat list: the offer, then
 * the key entry, then [restore] — derive, signed GET /backups/info, download, decrypt, and import into msgr.db in one
 * transaction — and only then [onDone] opens the chats, so the restored conversations are there when the list first
 * composes. A key that opens no backup reads "This key does not open a backup" and msgr.db is untouched. Always
 * FLAG_SECURE: the key is typed here. [restore] is a test seam.
 */
@Composable
fun RestoreRoute(
    onDone: () -> Unit,
    restore: suspend (Context, RecoveryKey) -> BackupResult<RestoreReport> = BackupRuntime::restore,
) {
    SecureWindow()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Not saveable: the typed key must not reach a saved-state Bundle.
    var entering by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }

    RestoreScreen(
        state = RestoreUiState(entering, input, busy, notice?.let { stringResource(it) }),
        onStart = { entering = true },
        onInput = {
            input = it
            notice = null
        },
        onSubmit = submit@{
            val key = RecoveryKey.parse(input) ?: return@submit
            if (busy) return@submit
            busy = true
            notice = null
            // Main.immediate: onDone navigates, and NavController must only be touched on the main thread.
            scope.launch(Dispatchers.Main.immediate) {
                val result = restore(context.applicationContext, key)
                busy = false
                if (result is BackupResult.Success) onDone() else notice = noticeFor(result)
            }
        },
        onSkip = onDone,
    )
}

/** The notice a failed restore shows. */
private fun noticeFor(result: BackupResult<RestoreReport>): Int = when (result) {
    BackupFailure.WrongKey -> R.string.restore_wrong_key
    BackupFailure.NoArchive -> R.string.restore_no_archive
    BackupFailure.StoreNotEmpty -> R.string.restore_not_empty
    else -> R.string.restore_failed
}
