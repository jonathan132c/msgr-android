package app.msgr.android.ui.conversation

import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Which arrived rows play an entrance (MSGR-21.1-ANDROID): every arrival at the bottom, only the user's own sends from
 * far up, never a received row the "New messages" pill counts; 70 ms apart in order, a peer's after the typing row's
 * 140 ms fade-out.
 */
class EntrancePlanTest {
    @Test
    fun `a send at the bottom lifts out of the composer at once`() {
        val plan = NewMessages.entrances(listOf(row("sent", SELF)), SELF, atBottom = true, typingShown = false)
        assertEquals(EntrancePlan(listOf(Entrance("sent", EntranceKind.Send, 0L)), false), plan, "plan was $plan")
    }

    @Test
    fun `a received message at the bottom rises in`() {
        val plan = NewMessages.entrances(listOf(row("in0", PEER)), SELF, atBottom = true, typingShown = false)
        assertEquals(EntrancePlan(listOf(Entrance("in0", EntranceKind.Receive, 0L)), false), plan, "plan was $plan")
    }

    @Test
    fun `a received message while scrolled away plays nothing - the pill counts it instead`() {
        val plan = NewMessages.entrances(listOf(row("in0", PEER)), SELF, atBottom = false, typingShown = true)
        assertEquals(EntrancePlan.NONE, plan, "plan was $plan")
    }

    @Test
    fun `a send while scrolled away still plays the send motion, but a received row beside it does not`() {
        val arrived = listOf(row("in0", PEER), row("sent", SELF))
        val plan = NewMessages.entrances(arrived, SELF, atBottom = false, typingShown = false)
        assertEquals(EntrancePlan(listOf(Entrance("sent", EntranceKind.Send, 0L)), false), plan, "plan was $plan")
    }

    @Test
    fun `three arriving together start 70 ms apart, in order`() {
        val arrived = listOf(row("in0", PEER), row("in1", PEER), row("in2", PEER))
        val plan = NewMessages.entrances(arrived, SELF, atBottom = true, typingShown = false)
        val starts = plan.entrances.map { it.id to it.delayMs }
        assertEquals(listOf("in0" to 0L, "in1" to 70L, "in2" to 140L), starts, "starts were $starts")
    }

    @Test
    fun `with the typing row showing a peer's message waits for its 140 ms fade-out`() {
        val plan = NewMessages.entrances(listOf(row("in0", PEER)), SELF, atBottom = true, typingShown = true)
        assertEquals(true, plan.typingOut, "typing fade-out in $plan")
        assertEquals(listOf(140L), plan.entrances.map { it.delayMs }, "delays in $plan")
    }

    @Test
    fun `the user's own send does not fade the typing row out`() {
        val plan = NewMessages.entrances(listOf(row("sent", SELF)), SELF, atBottom = true, typingShown = true)
        assertEquals(false, plan.typingOut, "typing fade-out in $plan")
        assertEquals(listOf(0L), plan.entrances.map { it.delayMs }, "delays in $plan")
    }

    @Test
    fun `opening, an older page, a status change or an expiry never reaches the plan`() {
        // The plan only ever sees NewestArrival's arrivals; none of these is one.
        val arrival = NewestArrival()
        val history = List(5) { "m$it" }
        val opened = arrival.observe(history)
        val older = arrival.observe(listOf("o0") + history)
        val status = arrival.observe(listOf("o0") + history)
        val expired = arrival.observe(listOf("o0") + history.dropLast(1))
        assertEquals(listOf(null, null, null, null), listOf(opened, older, status, expired), "arrivals")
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
