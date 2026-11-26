package app.msgr.core.stories

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StoryPlaybackTest {
    @Test
    fun `text photo and failure end at five seconds of active time`() {
        val playback = StoryPlayback()
        assertFalse(playback.advance(4999, running = true, motionEnabled = true), "4999 ms ended")
        assertEquals(0.9998f, playback.progress(true), 0.00001f, "linear progress")
        assertTrue(playback.advance(1, running = true, motionEnabled = true), "5000 ms did not end")
        assertEquals(1f, playback.progress(true), "completed progress")
    }

    @Test
    fun `hold and overlapping manual pause preserve elapsed time and remaining duration`() {
        val playback = StoryPlayback()
        playback.advance(1200, running = true, motionEnabled = true)
        repeat(2) { playback.advance(3000, running = false, motionEnabled = true) }
        assertEquals(1200L, playback.elapsedMs, "hold and manual pause accumulated time")
        assertFalse(playback.advance(3799, running = true, motionEnabled = true), "ended before remaining duration")
        assertTrue(playback.advance(1, running = true, motionEnabled = true), "remaining duration did not end")
    }

    @Test
    fun `reduced motion stays half filled and never advances over ten seconds`() {
        val playback = StoryPlayback()
        playback.advance(1000, running = true, motionEnabled = true)
        assertFalse(playback.advance(10_000, running = true, motionEnabled = false), "reduced motion ended")
        assertEquals(0.5f, playback.progress(false), "static bar")
        assertEquals(1000L, playback.elapsedMs, "reduced motion accumulated time")
    }
}
