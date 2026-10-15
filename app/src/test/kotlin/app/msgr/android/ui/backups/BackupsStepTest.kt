package app.msgr.android.ui.backups

import app.msgr.core.settings.PrivacySettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Which Backups step shows before and after msgr.db's privacy settings are read (MSGR-9.2-ANDROID). */
class BackupsStepTest {
    @Test
    fun `before the settings are read the tier step and its Continue never show`() {
        val shown = shownStep(step = null, privacy = null)

        assertNotEquals(BackupsStep.Tier, shown, "shown $shown")
        assertEquals(BackupsStep.Loading, shown, "shown $shown")
    }

    @Test
    fun `Continue goes nowhere before the settings are read, and to the key once they are`() {
        val unread = continueStep(privacy = null)
        val read = continueStep(privacy = PrivacySettings())

        assertNull(unread, "unread continued to $unread")
        assertEquals(BackupsStep.Key, read, "read continued to $read")
    }

    @Test
    fun `a step the user moved to wins over the settings`() {
        val shown = shownStep(step = BackupsStep.Key, privacy = null)

        assertEquals(BackupsStep.Key, shown, "shown $shown")
    }

    @Test
    fun `backups already on show the on step`() {
        val shown = shownStep(step = null, privacy = PrivacySettings(backupTier = "free"))

        assertEquals(BackupsStep.On, shown, "shown $shown")
    }

    @Test
    fun `backups off show the tier step`() {
        val shown = shownStep(step = null, privacy = PrivacySettings())

        assertEquals(BackupsStep.Tier, shown, "shown $shown")
    }
}
