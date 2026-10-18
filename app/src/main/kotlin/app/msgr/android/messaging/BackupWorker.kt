package app.msgr.android.messaging

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import app.msgr.android.log.MsgrLogger
import app.msgr.core.backup.BackupFailure
import app.msgr.core.backup.BackupResult

/**
 * The daily secure backup (MSGR-9.2-ANDROID): unique periodic work [BackupRuntime.WORK_NAME], every 24 h on an
 * unmetered network with the battery not low ([BackupRuntime.dailyRequest]). A thin shell over [BackupRuntime.runOnce],
 * like ExpiryRunner over :core's ExpiryWorker: nothing to do while backups are off, retry when the network went away
 * mid-run, and a refusal (a too-large free archive, a server refusal) waits for the next day. A stopped worker
 * (constraints lost, cancelled work) cancels the run at its next page boundary (MSGR-11.29-ANDROID); a Cancelled
 * result retries under WorkManager's own backoff, so a cancelled scan is never retried in a tight loop.
 *
 * Long-running (MSGR-11.35-ANDROID): before the run, the worker asks to become a dataSync foreground service
 * ([BackupNotifier.foregroundInfo]), so a scan, seal and upload longer than JobScheduler's execution window is not cut
 * off by that window — nothing is checkpointed, so such a backup would otherwise be stopped on every attempt. When the
 * system refuses the foreground start (API 31+ background-start limits, a background-restricted app), the run goes
 * ahead as ordinary windowed work, exactly as before. Either way a stop for lost constraints or
 * [BackupRuntime.turnOff] still cancels the run at its next page boundary.
 */
class BackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        goForeground()
        return when (BackupRuntime.runOnce(applicationContext)) {
            null, is BackupResult.Success -> Result.success()
            BackupFailure.NetworkUnavailable, BackupFailure.Cancelled -> Result.retry()
            else -> Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = BackupNotifier.foregroundInfo(applicationContext)

    /**
     * Requests the foreground grant; a refusal is logged and the run continues windowed. The API 31+
     * ForegroundServiceStartNotAllowedException is an IllegalStateException, as is WorkManager's own refusal.
     */
    private suspend fun goForeground() {
        try {
            setForeground(getForegroundInfo())
        } catch (
            // detekt SwallowedException: running windowed IS the handling; the event is logged without the detail.
            @Suppress("SwallowedException") e: IllegalStateException,
        ) {
            MsgrLogger.warn(TAG, "backup_foreground_refused")
        }
    }

    private companion object {
        const val TAG = "msgr.backup"
    }
}
