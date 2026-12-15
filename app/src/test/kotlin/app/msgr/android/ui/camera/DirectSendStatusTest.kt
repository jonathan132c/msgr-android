package app.msgr.android.ui.camera

import app.msgr.core.chatlist.ConversationRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-11.261-ANDROID: the conversation-mode Send bar's three not-ready states told apart on the signal itself —
 * still reading msgr.db (loading), msgr.db answered null for this chat (gone) and msgr.db did not open (failed) — so a
 * pending first read is never reported as a deleted chat, and a stale answer never outlives a failed open.
 */
class DirectSendStatusTest {
    private val mara = ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 3)

    @Test
    fun `a database still opening is loading, neither gone nor failed`() {
        val direct = directSendOf(Opened.Loading, read = null, onRetry = {})

        assertTrue(direct.loading, "loading: ${direct.describe()}")
        assertFalse(direct.gone, "gone: ${direct.describe()}")
        assertFalse(direct.failed, "failed: ${direct.describe()}")
        assertNull(direct.row, "row: ${direct.describe()}")
    }

    @Test
    fun `an open database whose first read is pending is loading, not gone`() {
        val direct = directSendOf(Opened.Ready(Unit), read = null, onRetry = {})

        assertTrue(direct.loading, "loading: ${direct.describe()}")
        assertFalse(direct.gone, "a pending read is not a deleted chat: ${direct.describe()}")
        assertFalse(direct.failed, "failed: ${direct.describe()}")
    }

    @Test
    fun `a finished read that found no row is gone, not loading`() {
        val direct = directSendOf(Opened.Ready(Unit), RowRead(null), onRetry = {})

        assertTrue(direct.gone, "gone: ${direct.describe()}")
        assertFalse(direct.loading, "loading: ${direct.describe()}")
        assertFalse(direct.failed, "failed: ${direct.describe()}")
        assertNull(direct.row, "row: ${direct.describe()}")
    }

    @Test
    fun `a finished read that found the row is that row with no flag`() {
        val direct = directSendOf(Opened.Ready(Unit), RowRead(mara), onRetry = {})

        assertSame(mara, direct.row, "row: ${direct.describe()}")
        assertFalse(direct.loading || direct.gone || direct.failed, "flags: ${direct.describe()}")
    }

    @Test
    fun `a failed open is failed whatever a stale read says`() {
        val direct = directSendOf(Opened.Failed, RowRead(null), onRetry = {})

        assertTrue(direct.failed, "failed: ${direct.describe()}")
        assertFalse(direct.loading, "loading: ${direct.describe()}")
        assertFalse(direct.gone, "a stale null read must not read as gone after a failed open: ${direct.describe()}")
        assertNull(directSendOf(Opened.Failed, RowRead(mara), onRetry = {}).row, "a stale row is not offered either")
    }

    @Test
    fun `Try again is passed through to the holder and runs once`() {
        var retries = 0
        val direct = directSendOf(Opened.Failed, read = null, onRetry = { retries++ })

        direct.onRetry()

        assertEquals(1, retries, "Try again calls")
    }

    private fun DirectSend.describe() = "row=$row loading=$loading gone=$gone failed=$failed"
}
