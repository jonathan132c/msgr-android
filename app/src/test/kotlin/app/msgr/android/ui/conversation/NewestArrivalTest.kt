package app.msgr.android.ui.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** When the conversation list scrolls to the bottom (MSGR-3.10-ANDROID): only for a newly arrived newest message. */
class NewestArrivalTest {
    private val history = List(5) { "m$it" }

    @Test
    fun `the first loaded page is a baseline, not an arrival`() {
        val arrival = NewestArrival()
        val empty = arrival.observe(emptyList())
        val loaded = arrival.observe(history)
        assertEquals(null, empty, "empty emission returned $empty")
        assertEquals(null, loaded, "first loaded page returned $loaded")
    }

    @Test
    fun `a new newest message is an arrival`() {
        val arrival = NewestArrival()
        arrival.observe(history)
        val result = arrival.observe(history + "sent")
        assertEquals("sent", result, "arrival was $result")
    }

    @Test
    fun `removing the newest row is not an arrival`() {
        val arrival = NewestArrival()
        arrival.observe(history)
        val result = arrival.observe(history.dropLast(1))
        assertEquals(null, result, "expired newest returned $result")
    }

    @Test
    fun `an older page or an unchanged newest is not an arrival`() {
        val arrival = NewestArrival()
        arrival.observe(history)
        val older = arrival.observe(listOf("o0", "o1") + history)
        val same = arrival.observe(listOf("o0", "o1") + history)
        assertEquals(null, older, "older page returned $older")
        assertEquals(null, same, "re-emission returned $same")
    }

    @Test
    fun `re-entering composition reloads from empty without an arrival`() {
        val arrival = NewestArrival()
        arrival.observe(emptyList())
        val restored = arrival.observe(history + "sent")
        assertEquals(null, restored, "restored list returned $restored")
    }
}
