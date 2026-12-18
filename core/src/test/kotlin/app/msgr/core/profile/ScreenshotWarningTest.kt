package app.msgr.core.profile

import app.msgr.core.chatlist.ConversationKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-33.6-ANDROID: the dot shows on a direct conversation's person only, never a group or Note to Self. */
class ScreenshotWarningTest {
    private val allowed = setOf(MARA, GROUP_ID, SELF)

    @Test
    fun `a direct chat shows the dot only for a peer in the allowed set`() {
        assertEquals(true, ScreenshotWarning.shows(ConversationKind.Direct, MARA, allowed), "allowed peer")
        assertEquals(false, ScreenshotWarning.shows(ConversationKind.Direct, "other", allowed), "peer not in the set")
        assertEquals(false, ScreenshotWarning.shows(ConversationKind.Direct, null, allowed), "no peer")
        assertEquals(false, ScreenshotWarning.shows(ConversationKind.Direct, MARA, emptySet()), "nothing allowed")
    }

    @Test
    fun `a group or Note to Self never shows it, whatever the set holds`() {
        ConversationKind.entries.filter { it != ConversationKind.Direct }.forEach { kind ->
            assertEquals(false, ScreenshotWarning.shows(kind, MARA, allowed), "$kind with an allowed peer aci")
            assertEquals(false, ScreenshotWarning.shows(kind, GROUP_ID, allowed), "$kind named by an allowed id")
            assertEquals(false, ScreenshotWarning.shows(kind, SELF, allowed), "$kind with the own aci")
        }
    }

    @Test
    fun `only the primary device follows its setting and its flag is the inverse`() {
        assertEquals(true, ScreenshotFlagSync.flagFor(1, blockScreenshots = false), "primary, not blocked")
        assertEquals(false, ScreenshotFlagSync.flagFor(1, blockScreenshots = true), "primary, blocked")
        assertEquals(null, ScreenshotFlagSync.flagFor(2, blockScreenshots = false), "linked device")
        assertEquals(null, ScreenshotFlagSync.flagFor(1, blockScreenshots = null), "unreadable setting")
    }

    private companion object {
        const val MARA = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val GROUP_ID = "4f1d2c3b-5a69-4788-9a0b-c1d2e3f40516"
        const val SELF = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
    }
}
