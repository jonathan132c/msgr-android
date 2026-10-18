package app.msgr.android.messaging

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.core.backup.BackupTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * The foreground catch-up for the daily backup (MSGR-11.35-ANDROID). On API 31+ the daily periodic run usually starts
 * in the background, where the system refuses its foreground grant, so a backup longer than JobScheduler's window is
 * cut off on every daily attempt and last_backup_at stops moving. On every app foreground (ProcessLifecycleOwner), once
 * that is [BackupSchedule.isOverdue], a one-time [BackupWorker] is enqueued under the daily run's constraints while the
 * app is visible, so that run's foreground start is allowed and it outlives the window. A run that failed for good
 * holds the catch-up off for [BackupSchedule.RETRY_HOURS]. Nothing happens while backups are off;
 * [BackupRuntime.turnOff] cancels a pending catch-up and clears the failed-attempt marker.
 */
object BackupCatchUp {
    private const val TAG = "msgr.backup"

    /** At most one backup runs at a time: the daily run and a catch-up never scan and upload side by side. */
    private val running = Mutex()

    /** The catch-up request: one [BackupWorker] run under the daily run's constraints. */
    fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<BackupWorker>()
        .setConstraints(BackupRuntime.constraints)
        .build()

    /** Checks for an overdue backup each time the whole app comes to the foreground. */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                BackupRuntime.scope.launch {
                    Messaging.guarded("backup_catch_up_failed") { catchUpIfOverdue(app, System.currentTimeMillis()) }
                }
            }
        }
    }

    /**
     * Enqueues the unique catch-up work [BackupRuntime.CATCH_UP_WORK_NAME] (KEEP: at most one pending or running) when
     * backups are on, the last successful backup is overdue at [now] and no run failed for good within the retry
     * window ([BackupSchedule.shouldCatchUp]). KEEP alone does not cover a FAILED catch-up, so without that window a
     * failure that repeats on every run would re-run a full backup on every app open. True when it was enqueued.
     */
    internal suspend fun catchUpIfOverdue(
        context: Context,
        now: Long,
    ): Boolean {
        val app = context.applicationContext
        val due = isOn(app) && dueAt(app, now)
        if (due) {
            WorkManager
                .getInstance(app)
                .enqueueUniqueWork(BackupRuntime.CATCH_UP_WORK_NAME, ExistingWorkPolicy.KEEP, request())
            MsgrLogger.info(TAG, "backup_catch_up_enqueued")
        }
        return due
    }

    /**
     * Runs [block] unless another backup is already running, in which case it returns null at once: a catch-up that
     * starts during the daily run (or the reverse) does nothing rather than scanning and uploading a second copy.
     */
    suspend fun <T> exclusive(block: suspend () -> T): T? {
        if (!running.tryLock()) return null
        return try {
            block()
        } finally {
            running.unlock()
        }
    }

    /** True while backups are on: a stored recovery key and tier, the two things [BackupRuntime.runOnce] needs. */
    // detekt InjectDispatcher: the Keystore-backed read belongs on IO; msgr.db opens on its writer.
    @Suppress("InjectDispatcher")
    suspend fun isOn(context: Context): Boolean {
        val app = context.applicationContext
        if (withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).recoveryKey() } == null) return false
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(app) }
        return BackupTier.fromWire(db.privacy.privacy.first().backupTier) != null
    }

    private suspend fun dueAt(
        app: Context,
        now: Long,
    ): Boolean {
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(app) }
        val privacy = db.privacy.privacy.first()
        return BackupSchedule.shouldCatchUp(privacy.lastBackupAt, privacy.lastBackupAttemptAt, now)
    }
}
