package app.msgr.android.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * One profile fetch per contact at a time (MSGR-11.24-ANDROID): a burst of key changes while a fetch runs becomes one
 * re-run, not a retry chain each, and a cancelled fetch frees its contact.
 */
class FetchCoalescerTest {
    @Test
    fun `a request while a fetch runs does not start another`() {
        val fetches = FetchCoalescer()

        val first = fetches.request(PEER)
        val during = List(5) { fetches.request(PEER) }

        assertEquals(true, first, "first request")
        assertEquals(List(5) { false }, during, "requests while running")
    }

    @Test
    fun `requests during a fetch become exactly one re-run`() {
        val fetches = FetchCoalescer()
        fetches.request(PEER)
        repeat(5) { fetches.request(PEER) }

        val rerun = fetches.finish(PEER)
        val afterRerun = fetches.finish(PEER)
        val next = fetches.request(PEER)

        assertEquals(true, rerun, "re-run after requests arrived")
        assertEquals(false, afterRerun, "a second re-run")
        assertEquals(true, next, "a request once the fetch ended")
    }

    @Test
    fun `contacts are independent and a cancelled fetch frees its contact`() {
        val fetches = FetchCoalescer()
        fetches.request(PEER)

        val other = fetches.request(OTHER)
        fetches.request(PEER)
        fetches.abandon(PEER)
        val afterCancel = fetches.request(PEER)

        assertEquals(true, other, "another contact's request")
        assertEquals(true, afterCancel, "request after a cancelled fetch")
        assertEquals(false, fetches.finish(PEER), "the dropped re-run came back")
    }

    private companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val OTHER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
    }
}
