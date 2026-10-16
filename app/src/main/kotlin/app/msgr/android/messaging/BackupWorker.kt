package app.msgr.android.messaging

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.msgr.core.backup.BackupFailure
import app.msgr.core.backup.BackupResult

/**
 * The daily secure backup (MSGR-9.2-ANDROID): unique periodic work [BackupRuntime.WORK_NAME], every 24 h on an
 * unmetered network with the battery not low ([BackupRuntime.dailyRequest]). A thin shell over [BackupRuntime.runOnce],
 * like ExpiryRunner over :core's ExpiryWorker: nothing to do while backups are off, retry when the network went away
 * mid-run, and a refusal (a too-large free archive, a server refusal) waits for the next day.
 */
class BackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (BackupRuntime.runOnce(applicationContext)) {
        null, is BackupResult.Success -> Result.success()
        BackupFailure.NetworkUnavailable -> Result.retry()
        else -> Result.failure()
    }
}
