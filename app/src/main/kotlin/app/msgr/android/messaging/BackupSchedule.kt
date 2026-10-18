package app.msgr.android.messaging

import java.util.concurrent.TimeUnit

/**
 * When a foreground catch-up backup is due (MSGR-11.35-ANDROID). Pure, so it tests on the JVM: the daily run's
 * background foreground grant is usually refused on API 31+, so a backup longer than JobScheduler's window never
 * completes there and last_backup_at stops moving; once it is older than a missed daily run, the next app foreground
 * enqueues a catch-up ([BackupCatchUp.catchUpIfOverdue]) that may start in the foreground.
 */
internal object BackupSchedule {
    /** One daily period plus half a period of flex: a run that merely started late is not yet overdue. */
    const val OVERDUE_HOURS = 36L

    /** True when no backup has completed yet ([lastBackupAt] null) or the last one is [OVERDUE_HOURS] old at [now]. */
    fun isOverdue(
        lastBackupAt: Long?,
        now: Long,
    ): Boolean = lastBackupAt == null || now - lastBackupAt >= TimeUnit.HOURS.toMillis(OVERDUE_HOURS)
}
