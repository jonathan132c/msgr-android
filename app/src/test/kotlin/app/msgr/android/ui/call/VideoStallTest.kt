package app.msgr.android.ui.call

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** When a call tile hides a track whose frames stopped — the peer turned their camera off (MSGR-8.2-ANDROID). */
class VideoStallTest {
    @Test
    fun `a track that never delivered a frame is stalled`() {
        val stalled = VideoStall.stalled(lastFrameAt = null, now = 10_000L)
        assertTrue(stalled, "stalled was $stalled")
    }

    @Test
    fun `a track with a recent frame is live`() {
        val stalled = VideoStall.stalled(lastFrameAt = 10_000L, now = 10_000L + VideoStall.STALL_MS - 1)
        assertFalse(stalled, "stalled was $stalled")
    }

    @Test
    fun `a track with no frame for the stall window is stalled`() {
        val stalled = VideoStall.stalled(lastFrameAt = 10_000L, now = 10_000L + VideoStall.STALL_MS)
        assertTrue(stalled, "stalled was $stalled")
    }

    @Test
    fun `frames resuming make a stalled track live again`() {
        val resumed = VideoStall.stalled(lastFrameAt = 20_000L, now = 20_100L)
        assertFalse(resumed, "stalled was $resumed")
    }
}
