package app.msgr.core.screenshots

import app.msgr.core.content.Content
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.screenshots.ScreenshotFlow.A
import app.msgr.core.screenshots.ScreenshotFlow.T
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-33.9-ANDROID AC9, the core half: a received screenshotLock updates that one device's report and nothing else —
 * [ReceiveResult.ScreenshotLockUpdated], no message row, no conversation, no notification candidate (the app's gate
 * admits only a stored message). The newest report per sending device wins; any locked device keeps the peer locked.
 */
class ScreenshotLockReceiveTest {
    private val pair = ScreenshotPair()
    private val b = pair.b

    private fun lockFrom(
        device: Party,
        locked: Boolean,
        at: Long,
    ) = device.sender.send(ScreenshotFlow.B, Content.ScreenshotLock(at, locked), at)

    @Test
    fun `a lock from one of Mara's devices is stored as that device's report and creates no row`() {
        val before = b.messages.messages(pair.bChat.id).size

        lockFrom(pair.a1, true, T + 1_000)
        val results = b.pump()

        assertEquals(listOf<ReceiveResult>(ReceiveResult.ScreenshotLockUpdated), results, "results $results")
        assertTrue(b.screenshots.peerReportsLocked(A), "the report was not stored")
        assertEquals(before, b.messages.messages(pair.bChat.id).size, "a lock created a message row")
        val rows = b.messages.messages(pair.bChat.id)
        assertEquals(emptyList<Any>(), rows, "rows: $rows")
    }

    @Test
    fun `a newer false from that device clears it and an older true after it is ignored`() {
        lockFrom(pair.a1, true, T + 1_000)
        lockFrom(pair.a1, false, T + 2_000)
        b.pump()
        assertFalse(b.screenshots.peerReportsLocked(A), "a newer unlock did not clear the report")

        lockFrom(pair.a1, true, T + 1_500)
        val results = b.pump()

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), results, "results $results")
        assertFalse(b.screenshots.peerReportsLocked(A), "an older true after a newer false locked the peer again")
    }

    @Test
    fun `another device's true keeps the peer locked while the first device is unlocked`() {
        lockFrom(pair.a1, false, T + 1_000)
        lockFrom(pair.a2, true, T + 1_000)
        b.pump()

        assertTrue(b.screenshots.peerReportsLocked(A), "device 2 reported locked and the peer reads unlocked")
        lockFrom(pair.a1, false, T + 2_000)
        b.pump()
        assertTrue(b.screenshots.peerReportsLocked(A), "device 1's newer unlock cleared device 2's lock")
    }

    @Test
    fun `a lock from an account with no chat creates nothing`() {
        val lone = Party("00000000-0000-4000-8000-000000000099", pair.relay, { pair.now })

        lockFrom(lone, true, T + 1_000)
        val results = b.pump()

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), results, "results $results")
        assertEquals(null, b.messages.findDirectConversation(lone.aci), "a lock created a chat")
        assertFalse(b.screenshots.peerReportsLocked(lone.aci), "a stranger's lock was stored")
    }
}
