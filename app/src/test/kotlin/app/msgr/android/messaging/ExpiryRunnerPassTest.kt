package app.msgr.android.messaging

import app.msgr.android.messaging.ExpiryRunner.Outcome
import app.msgr.android.messaging.ExpiryRunner.Wait
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.26-ANDROID: one expiry pass builds the messaging runtime ([ExpiryRunner.pass]'s `expire`) only when the
 * lean probe of msgr.db says a message is due — never on a cold start with nothing timed or nothing due yet.
 */
class ExpiryRunnerPassTest {
    private var expireCalls = 0

    private fun pass(
        probed: Outcome,
        ran: Outcome = Outcome.Due(null),
    ): Wait = runBlocking {
        ExpiryRunner.pass(
            probe = { probed },
            expire = {
                expireCalls++
                ran
            },
            now = { NOW },
        )
    }

    @Test
    fun `nothing timed waits for a wake-up without building the runtime`() {
        val wait = pass(Outcome.Due(null))

        assertEquals(Wait.ForWake, wait, "wait")
        assertEquals(0, expireCalls, "runtime builds")
    }

    @Test
    fun `a message due later waits until then without building the runtime`() {
        val wait = pass(Outcome.Due(NOW + 5_000))

        assertEquals(Wait.For(5_000), wait, "wait")
        assertEquals(0, expireCalls, "runtime builds")
    }

    @Test
    fun `a message due now runs the expiry and then waits for the next due time`() {
        val wait = pass(Outcome.Due(NOW), ran = Outcome.Due(NOW + 30_000))

        assertEquals(Wait.For(30_000), wait, "wait")
        assertEquals(1, expireCalls, "runtime builds")
    }

    @Test
    fun `no credential stops the loop, a failed run retries 30 s later`() {
        assertEquals(Wait.Stop, pass(Outcome.Stop), "no credential")
        assertEquals(0, expireCalls, "runtime builds without a credential")
        assertEquals(Wait.For(30_000), pass(Outcome.Due(NOW - 1), ran = Outcome.Failed), "failed run")
        assertEquals(Wait.Stop, pass(Outcome.Due(NOW - 1), ran = Outcome.Stop), "no runtime")
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
