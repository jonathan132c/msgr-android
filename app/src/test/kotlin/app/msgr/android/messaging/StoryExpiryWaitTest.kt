package app.msgr.android.messaging

import app.msgr.android.messaging.StoryExpiryRunner.Wait
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-11.157-ANDROID: what [StoryExpiryRunner]'s loop waits after a pass ([StoryExpiryRunner.waitAfter], pure so
 * the JVM pins it, as ExpiryRunnerPassTest pins the message expiry loop). A due time that is still past after a pass
 * that started later can only be a row the pass could not delete; the loop then backs off instead of running another
 * pass at once — never a wait of 0 or less. MSGR-11.158-ANDROID: future deadlines use the clock AFTER the pass, so
 * elapsed work does not extend them; a deadline reached or crossed during the pass waits only 1 ms.
 */
class StoryExpiryWaitTest {
    @Test
    fun `a story due later waits exactly until then`() {
        assertEquals(Wait.For(5_000), StoryExpiryRunner.waitAfter(false, NOW + 5_000, NOW, NOW), "wait")
        assertEquals(Wait.For(1), StoryExpiryRunner.waitAfter(false, NOW + 1, NOW, NOW), "wait one ms early")
    }

    @Test
    fun `a completed pass does not extend the next deadline`() {
        val wait = StoryExpiryRunner.waitAfter(
            passFailed = false,
            nextAt = NOW + 5_000,
            passStartedAt = NOW,
            nowAfterPass = NOW + 2_000,
        )

        assertEquals(Wait.For(3_000), wait, "wait after a 2 s pass")
    }

    @Test
    fun `a deadline reached during the pass waits one millisecond`() {
        val wait = StoryExpiryRunner.waitAfter(
            passFailed = false,
            nextAt = NOW + 5_000,
            passStartedAt = NOW,
            nowAfterPass = NOW + 5_000,
        )

        assertEquals(Wait.For(1), wait, "deadline reached at pass end")
    }

    @Test
    fun `a deadline crossed during the pass waits one millisecond`() {
        val wait = StoryExpiryRunner.waitAfter(
            passFailed = false,
            nextAt = NOW + 5_000,
            passStartedAt = NOW,
            nowAfterPass = NOW + 6_000,
        )

        assertEquals(Wait.For(1), wait, "deadline crossed before pass end")
    }

    @Test
    fun `nothing stored waits for a wake-up alone`() {
        for (finishedAt in listOf(NOW, NOW + 2_000, NOW + 6_000)) {
            val wait = StoryExpiryRunner.waitAfter(false, null, NOW, finishedAt)
            assertEquals(Wait.ForWake, wait, "empty store after pass ending at $finishedAt")
        }
    }

    @Test
    fun `a failed pass retries 30 s later`() {
        for (next in listOf(null, 0L, NOW - 1, NOW, NOW + 1, NOW + 5_000)) {
            for (finishedAt in listOf(NOW, NOW + 2_000, NOW + 6_000)) {
                val wait = StoryExpiryRunner.waitAfter(true, next, NOW, finishedAt)
                assertEquals(Wait.For(RETRY_MS), wait, "failed pass next=$next finishedAt=$finishedAt")
            }
        }
    }

    @Test
    fun `a due time the pass did not delete backs off instead of passing again at once`() {
        for (next in listOf(NOW, NOW - 1, 0L)) {
            for (finishedAt in listOf(NOW, NOW + 6_000)) {
                val wait = StoryExpiryRunner.waitAfter(false, next, NOW, finishedAt)
                assertEquals(Wait.For(RETRY_MS), wait, "due at or before start next=$next finishedAt=$finishedAt")
            }
        }
    }

    @Test
    fun `no outcome ever waits 0 ms or less`() {
        val nextTimes = listOf(null, 0L, NOW - 1, NOW, NOW + 1, NOW + 5_000, NOW + 30_000)
        val finishTimes = listOf(
            NOW - 1,
            NOW,
            NOW + 1,
            NOW + 2_000,
            NOW + 5_000,
            NOW + 6_000,
            NOW + 30_000,
            NOW + 30_001,
        )
        for (failed in listOf(false, true)) {
            for (next in nextTimes) {
                for (finishedAt in finishTimes) {
                    val wait = StoryExpiryRunner.waitAfter(failed, next, NOW, finishedAt)
                    assertTrue(
                        wait !is Wait.For || wait.ms > 0,
                        "failed=$failed next=$next end=$finishedAt waited $wait",
                    )
                }
            }
        }
    }

    private companion object {
        const val NOW = 1_767_225_600_000L
        const val RETRY_MS = 30_000L
    }
}
