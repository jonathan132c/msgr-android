package app.msgr.core.privacy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The app-lock gate's bounded msgr.db open retry (MSGR-11.15-ANDROID): it doubles, caps, and then gives up. */
class OpenRetryTest {
    @Test
    fun `the wait doubles from 250 ms after each failed open`() {
        val delays = (1..5).map { OpenRetry.delayAfter(it) }
        assertEquals(listOf(250L, 500L, 1_000L, 2_000L, 4_000L), delays, "delays after failures 1..5: $delays")
    }

    @Test
    fun `the wait never exceeds the 5 s cap`() {
        val delays = (1 until OpenRetry.MAX_FAILURES).map { OpenRetry.delayAfter(it) ?: -1L }
        val over = delays.filter { it > OpenRetry.MAX_DELAY_MS }
        assertEquals(emptyList<Long>(), over, "delays over the cap: $over (all: $delays)")
    }

    @Test
    fun `it gives up at MAX_FAILURES instead of retrying forever`() {
        val atCap = OpenRetry.delayAfter(OpenRetry.MAX_FAILURES)
        assertNull(atCap, "delay after ${OpenRetry.MAX_FAILURES} failures: $atCap")
        val beyond = OpenRetry.delayAfter(OpenRetry.MAX_FAILURES + 10)
        assertNull(beyond, "delay after ${OpenRetry.MAX_FAILURES + 10} failures: $beyond")
    }

    @Test
    fun `zero failures is a caller bug`() {
        assertThrows<IllegalArgumentException> { OpenRetry.delayAfter(0) }
    }
}
