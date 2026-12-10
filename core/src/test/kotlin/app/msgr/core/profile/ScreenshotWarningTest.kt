package app.msgr.core.profile

import app.msgr.core.chatlist.ConversationKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-33.6-ANDROID: the dot is for a person's avatar only, and only for a stored flag of true. */
class ScreenshotWarningTest {
    @Test
    fun `a direct conversation names its peer, a group and Note to Self name nobody`() {
        assertEquals(PEER, ScreenshotWarning.personAci(ConversationKind.Direct, PEER), "direct")
        assertEquals(null, ScreenshotWarning.personAci(ConversationKind.Group, PEER), "group")
        // Note to Self's peer is this account's OWN aci: it must never read as a person who allows screenshots.
        assertEquals(null, ScreenshotWarning.personAci(ConversationKind.Self, OWN), "Note to Self")
        assertEquals(null, ScreenshotWarning.personAci(ConversationKind.Direct, null), "a direct row without a peer")
    }

    @Test
    fun `only a stored true shows the dot`() {
        assertEquals(true, ScreenshotWarning.shows(true), "true")
        assertEquals(false, ScreenshotWarning.shows(false), "false")
        assertEquals(false, ScreenshotWarning.shows(null), "absent or unreadable")
    }

    private companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val OWN = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
    }
}
