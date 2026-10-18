package app.msgr.android.messaging

import app.msgr.core.backup.BackupFailure
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

/** MSGR-11.35-ANDROID: when a foreground catch-up backup is due. */
class BackupScheduleTest {
    private val now = 1_700_000_000_000L

    @Test
    fun `backups that never completed are overdue`() {
        assertTrue(BackupSchedule.isOverdue(lastBackupAt = null, now = now), "no last backup was not overdue")
    }

    @Test
    fun `a backup within the daily period plus flex is not overdue`() {
        val last = now - TimeUnit.HOURS.toMillis(BackupSchedule.OVERDUE_HOURS) + 1
        assertFalse(BackupSchedule.isOverdue(last, now), "a backup ${now - last} ms old was overdue")
    }

    @Test
    fun `a backup a missed daily run old is overdue`() {
        val last = now - TimeUnit.HOURS.toMillis(BackupSchedule.OVERDUE_HOURS)
        assertTrue(BackupSchedule.isOverdue(last, now), "a backup ${now - last} ms old was not overdue")
    }

    @Test
    fun `a last backup after now (clock moved back) is not overdue`() {
        assertFalse(BackupSchedule.isOverdue(now + 1, now), "a future last backup was overdue")
    }

    @Test
    fun `an overdue backup with no failed attempt catches up`() {
        assertTrue(BackupSchedule.shouldCatchUp(null, lastAttemptAt = null, now = now), "no attempt did not catch up")
    }

    @Test
    fun `an overdue backup that failed within the retry window does not catch up`() {
        val attempt = now - TimeUnit.HOURS.toMillis(BackupSchedule.RETRY_HOURS) + 1
        val due = BackupSchedule.shouldCatchUp(null, attempt, now)
        assertFalse(due, "a failed attempt ${now - attempt} ms old caught up again")
    }

    @Test
    fun `an overdue backup whose failed attempt is past the retry window catches up`() {
        val attempt = now - TimeUnit.HOURS.toMillis(BackupSchedule.RETRY_HOURS)
        val due = BackupSchedule.shouldCatchUp(null, attempt, now)
        assertTrue(due, "a failed attempt ${now - attempt} ms old did not catch up")
    }

    @Test
    fun `only a lost network or a stopped run is retried, every other failure is terminal`() {
        val retried = listOf(BackupFailure.NetworkUnavailable, BackupFailure.Cancelled)
        val terminal = listOf(BackupFailure.TooLargeForTier, BackupFailure.NotFound, BackupFailure.Rejected(500))
        retried.forEach { assertTrue(BackupSchedule.isRetried(it), "$it was not retried") }
        terminal.forEach { assertFalse(BackupSchedule.isRetried(it), "$it was retried") }
    }

    @Test
    fun `a recent backup does not catch up even with an old failed attempt`() {
        val last = now - TimeUnit.HOURS.toMillis(1)
        val attempt = now - TimeUnit.HOURS.toMillis(BackupSchedule.RETRY_HOURS * 2)
        assertFalse(BackupSchedule.shouldCatchUp(last, attempt, now), "a backup an hour old caught up")
    }
}
