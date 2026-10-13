package app.msgr.android.push

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MSGR-11.20-ANDROID: an FCM wake returns inside its budget even when the drain is stuck in one blocking call;
 * the drain is left to finish in the background rather than interrupted mid-protocol-work.
 */
class WakeBudgetTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @AfterEach
    fun tearDown() = scope.cancel()

    @Test
    fun `a drain that overruns the wake budget is left running and the wake returns within it`() {
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)

        val inBudget =
            assertTimeoutPreemptively(Duration.ofSeconds(BOUND_SECONDS)) {
                runWithinBudget(scope, budgetMs = 100) {
                    // A blocking HTTP call that cannot be cancelled cooperatively.
                    release.await(BOUND_SECONDS, TimeUnit.SECONDS)
                    finished.countDown()
                }
            }

        assertFalse(inBudget, "the overrunning drain was reported as finished inside the budget")
        assertEquals(1L, finished.count, "the drain finished before it was released")
        release.countDown()
        assertTrue(finished.await(BOUND_SECONDS, TimeUnit.SECONDS), "the background drain never finished")
    }

    @Test
    fun `a drain that finishes inside the budget returns true`() {
        val ran = AtomicBoolean(false)

        val inBudget = runWithinBudget(scope, budgetMs = BOUND_SECONDS * 1_000) { ran.set(true) }

        assertTrue(inBudget, "a fast drain was reported as overrunning")
        assertTrue(ran.get(), "the drain never ran")
    }

    private companion object {
        const val BOUND_SECONDS = 5L
    }
}
