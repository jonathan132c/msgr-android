package app.msgr.android.messaging

import app.msgr.android.messaging.StoryExpiryRunner.Wait
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-11.157-ANDROID: what [StoryExpiryRunner]'s loop waits after a pass ([StoryExpiryRunner.waitAfter], pure so
 * the JVM pins it, as ExpiryRunnerPassTest pins the message expiry loop). A due time that is still past after a pass
 * that started later can only be a row the pass could not delete; the loop then backs off instead of running another
 * pass at once — never a wait of 0 or less.
 */
class StoryExpiryWaitTest {
    @Test
    fun `a story due later waits exactly until then`() {
        assertEquals(Wait.For(5_000), StoryExpiryRunner.waitAfter(false, NOW + 5_000, NOW), "wait")
        assertEquals(Wait.For(1), StoryExpiryRunner.waitAfter(false, NOW + 1, NOW), "wait one ms early")
    }

    @Test
    fun `nothing stored waits for a wake-up alone`() {
        assertEquals(Wait.ForWake, StoryExpiryRunner.waitAfter(false, null, NOW), "wait")
    }

    @Test
    fun `a failed pass retries 30 s later`() {
        assertEquals(Wait.For(RETRY_MS), StoryExpiryRunner.waitAfter(true, null, NOW), "wait")
    }

    @Test
    fun `a due time the pass did not delete backs off instead of passing again at once`() {
        assertEquals(Wait.For(RETRY_MS), StoryExpiryRunner.waitAfter(false, NOW, NOW), "due at the pass start")
        assertEquals(Wait.For(RETRY_MS), StoryExpiryRunner.waitAfter(false, NOW - 1, NOW), "due before it")
        assertEquals(Wait.For(RETRY_MS), StoryExpiryRunner.waitAfter(false, 0, NOW), "due long before it")
    }

    @Test
    fun `no outcome ever waits 0 ms or less`() {
        val nextTimes = listOf(null, 0L, NOW - 1, NOW, NOW + 1, NOW + 30_000)
        for (failed in listOf(false, true)) {
            for (next in nextTimes) {
                val wait = StoryExpiryRunner.waitAfter(failed, next, NOW)
                assertTrue(wait !is Wait.For || wait.ms > 0, "failed=$failed next=$next waited $wait")
            }
        }
    }

    private companion object {
        const val NOW = 1_767_225_600_000L
        const val RETRY_MS = 30_000L
    }
}
