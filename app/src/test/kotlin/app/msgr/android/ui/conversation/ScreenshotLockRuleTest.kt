package app.msgr.android.ui.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-33.9-ANDROID: the rule that turns "does this chat require screenshot blocking" and the Block screenshots setting
 * into what the conversation screen draws. A requirement not read yet draws the header only ([ScreenshotLock.Pending]);
 * a required chat is locked while the setting is off OR not read yet (fail closed); a chat that does not require
 * blocking is open whatever the setting says.
 */
class ScreenshotLockRuleTest {
    @Test
    fun `a requirement msgr-db has not answered yet shows nothing but the header`() {
        assertEquals(ScreenshotLock.Pending, ScreenshotLockRule.of(requires = null, setting = true, group = false))
        assertEquals(ScreenshotLock.Pending, ScreenshotLockRule.of(requires = null, setting = null, group = true))
    }

    @Test
    fun `a required chat is locked while the setting is off, with the card for its kind`() {
        assertEquals(ScreenshotLock.Direct, ScreenshotLockRule.of(requires = true, setting = false, group = false))
        assertEquals(ScreenshotLock.Group, ScreenshotLockRule.of(requires = true, setting = false, group = true))
    }

    @Test
    fun `a required chat is locked while the setting is still unread, never open`() {
        assertEquals(ScreenshotLock.Direct, ScreenshotLockRule.of(requires = true, setting = null, group = false))
        assertEquals(ScreenshotLock.Group, ScreenshotLockRule.of(requires = true, setting = null, group = true))
    }

    @Test
    fun `a required chat is open once the setting is on, and an unrequired one whatever the setting says`() {
        assertNull(ScreenshotLockRule.of(requires = true, setting = true, group = false))
        listOf(true, false, null).forEach { setting ->
            assertNull(ScreenshotLockRule.of(requires = false, setting = setting, group = false), "setting=$setting")
        }
    }
}
