package app.msgr.android.messaging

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
}
