package app.msgr.core.live

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-3.7-ANDROID: 1, 2, 4 … 60 s, jitter at most 20 %, back to 1 s on reset. */
class ReconnectBackoffTest {
    private fun delays(
        random: Double,
        count: Int,
    ): List<Long> {
        val backoff = ReconnectBackoff { random }
        return List(count) { backoff.next() }
    }

    @Test
    fun `without jitter the delays double from 1 s and stop at 60 s`() {
        val actual = delays(random = 0.5, count = 9)

        assertEquals(
            listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L, 60_000L),
            actual,
            "delays",
        )
    }

    @Test
    fun `jitter stays within 20 percent at both extremes`() {
        assertEquals(listOf(800L, 1_600L, 3_200L), delays(random = 0.0, count = 3), "lowest jitter")
        assertEquals(listOf(1_200L, 2_400L, 4_800L), delays(random = 1.0, count = 3), "highest jitter")
    }

    @Test
    fun `jitter never takes a delay past the 60 s cap`() {
        val capped = delays(random = 1.0, count = 8).last()

        assertEquals(ReconnectBackoff.MAX_MS, capped, "capped delay with +20 % jitter")
    }

    @Test
    fun `reset starts over at 1 s`() {
        val backoff = ReconnectBackoff { 0.5 }
        repeat(5) { backoff.next() }

        backoff.reset()

        assertEquals(1_000L, backoff.next(), "first delay after reset")
    }

    @Test
    fun `many attempts never overflow`() {
        val backoff = ReconnectBackoff { 0.5 }

        val last = List(200) { backoff.next() }.last()

        assertEquals(60_000L, last, "delay after 200 attempts")
    }
}
