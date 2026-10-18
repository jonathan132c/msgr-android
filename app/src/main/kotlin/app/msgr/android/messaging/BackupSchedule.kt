package app.msgr.android.messaging

import app.msgr.core.backup.BackupFailure
import app.msgr.core.backup.BackupResult
import java.util.concurrent.TimeUnit

/**
 * When a foreground catch-up backup is due (MSGR-11.35-ANDROID). Pure, so it tests on the JVM: the daily run's
 * background foreground grant is usually refused on API 31+, so a backup longer than JobScheduler's window never
 * completes there and last_backup_at stops moving; once it is older than a missed daily run, the next app foreground
 * enqueues a catch-up ([BackupCatchUp.catchUpIfOverdue]) that may start in the foreground. A run that failed for good
 * (last_backup_attempt_at) holds the catch-up off for [RETRY_HOURS], so a failure that repeats on every run is not
 * re-run on every app open.
 */
internal object BackupSchedule {
    /** One daily period plus half a period of flex: a run that merely started late is not yet overdue. */
    const val OVERDUE_HOURS = 36L

    /** After a run that failed for good, the next catch-up waits one daily period. */
    const val RETRY_HOURS = 24L

    /** True when no backup has completed yet ([lastBackupAt] null) or the last one is [OVERDUE_HOURS] old at [now]. */
    fun isOverdue(
        lastBackupAt: Long?,
        now: Long,
    ): Boolean = lastBackupAt == null || now - lastBackupAt >= TimeUnit.HOURS.toMillis(OVERDUE_HOURS)

    /**
     * True when a catch-up should be enqueued at [now]: the backup [isOverdue] and no run has failed for good
     * ([lastAttemptAt]) within the last [RETRY_HOURS].
     */
    fun shouldCatchUp(
        lastBackupAt: Long?,
        lastAttemptAt: Long?,
        now: Long,
    ): Boolean = isOverdue(lastBackupAt, now) &&
        (lastAttemptAt == null || now - lastAttemptAt >= TimeUnit.HOURS.toMillis(RETRY_HOURS))

    /**
     * True for the failures [BackupWorker] retries under WorkManager's backoff (the network went away, the run was
     * stopped): that work stays enqueued, so the catch-up's KEEP already covers it. Every other failure is terminal
     * and records last_backup_attempt_at ([BackupRuntime.runOnce]).
     */
    fun isRetried(result: BackupResult<*>?): Boolean = result == BackupFailure.NetworkUnavailable ||
        result == BackupFailure.Cancelled
}
