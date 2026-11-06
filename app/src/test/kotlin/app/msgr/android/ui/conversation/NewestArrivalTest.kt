package app.msgr.android.ui.conversation

import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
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

    // MSGR-21.4-ANDROID: what an arrival does — scroll, or the "New messages" pill.

    @Test
    fun `an arrival remembers the newest of the emission before it`() {
        val arrival = NewestArrival()
        arrival.observe(history)
        arrival.observe(history + "in0")
        assertEquals("m4", arrival.previousNewest, "previous newest was ${arrival.previousNewest}")
    }

    @Test
    fun `a received message while away shows the pill counting 1 then 2`() {
        val one = NewMessages.outcome(listOf(row("in0", PEER)), SELF, atBottom = false, unread = 0)
        val two = NewMessages.outcome(listOf(row("in1", PEER)), SELF, atBottom = false, unread = 1)
        assertEquals(ArrivalOutcome.ShowPill(1), one, "first arrival was $one")
        assertEquals(ArrivalOutcome.ShowPill(2), two, "second arrival was $two")
    }

    @Test
    fun `a received message at the bottom scrolls`() {
        val outcome = NewMessages.outcome(listOf(row("in0", PEER)), SELF, atBottom = true, unread = 0)
        assertEquals(ArrivalOutcome.ScrollToNewest, outcome, "at the bottom was $outcome")
    }

    @Test
    fun `a sent message scrolls even from far up and with a pill showing`() {
        val outcome = NewMessages.outcome(listOf(row("sent", SELF)), SELF, atBottom = false, unread = 3)
        assertEquals(ArrivalOutcome.ScrollToNewest, outcome, "sent while away was $outcome")
    }

    @Test
    fun `two received rows in one emission count two`() {
        val both = listOf(row("in0", PEER), row("in1", PEER))
        val outcome = NewMessages.outcome(both, SELF, atBottom = false, unread = 0)
        assertEquals(ArrivalOutcome.ShowPill(2), outcome, "two at once was $outcome")
    }

    @Test
    fun `the arrived rows are the ones after the previous newest`() {
        val rows = history.map { row(it, PEER) } + row("in0", PEER) + row("in1", PEER)
        val arrived = NewMessages.arrivedRows(rows, previousNewest = "m4").map { it.id }
        val unknown = NewMessages.arrivedRows(rows, previousNewest = "gone").map { it.id }
        assertEquals(listOf("in0", "in1"), arrived, "after m4 were $arrived")
        assertEquals(listOf("in1"), unknown, "with an unknown previous newest were $unknown")
    }

    @Test
    fun `at the bottom means item 0 first at offset 0`() {
        val atStart = NewMessages.isAtBottom(firstIndex = 0, firstOffset = 0)
        val nudged = NewMessages.isAtBottom(firstIndex = 0, firstOffset = 5)
        val oneUp = NewMessages.isAtBottom(firstIndex = 1, firstOffset = 0)
        val away = NewMessages.isAtBottom(firstIndex = 40, firstOffset = 12)
        assertEquals(true, atStart, "item 0 at offset 0 was $atStart")
        assertEquals(false, nudged, "item 0 scrolled 5px was $nudged")
        assertEquals(false, oneUp, "item 1 first was $oneUp")
        assertEquals(false, away, "far up was $away")
    }

    @Test
    fun `no pill on open, an older page or the newest row expiring`() {
        val arrival = NewestArrival()
        val opened = arrival.observe(history)
        val older = arrival.observe(listOf("o0") + history)
        val expired = arrival.observe(listOf("o0") + history.dropLast(1))
        val arrivals = listOf(opened, older, expired)
        assertEquals(listOf(null, null, null), arrivals, "arrivals were $arrivals")
    }

    private fun row(
        id: String,
        sender: String,
    ) = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = sender,
        sentAt = 0L,
        body = id,
        status = MessageStatus.Delivered,
    )

    private companion object {
        const val SELF = "self-aci"
        const val PEER = "peer-aci"
    }
}
