package app.msgr.core.calls

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-8.7-ANDROID: the Calls tab's display rules and the one call policy, on the JVM. */
class CallHistoryTest {
    private val mara = ConversationRow(id = "mara", peerAci = MARA, title = "Mara Okafor")

    private fun entry(
        record: CallRecord,
        sender: String,
        conversation: ConversationRow = mara,
        id: String = "row",
    ) = CallHistoryEntry(
        MessageRow(
            id = id,
            conversationId = conversation.id,
            senderAci = sender,
            sentAt = T0,
            body = record.toBody(),
            kind = MessageKind.Call,
        ),
        conversation,
    )

    @Test
    fun `a row carries the resolved title, direction, medium, outcome and start time`() {
        val item = CallHistory.item(entry(CallRecord(CallOutcome.Missed, video = true, callId = "c"), sender = MARA))

        assertEquals("Mara Okafor", item.title, "title")
        assertFalse(item.outgoing, "a row the peer sent is incoming")
        assertTrue(item.video, "medium")
        assertEquals(CallOutcome.Missed, item.outcome, "outcome")
        assertEquals(T0, item.at, "time")
        assertEquals("mara", item.conversationId, "conversation")
        assertEquals(MARA, item.peerAci, "peer")
    }

    @Test
    fun `only a call that connected has a duration`() {
        val ended = CallHistory.item(entry(CallRecord(CallOutcome.Ended, false, 65_000), sender = SELF))
        assertEquals(65_000L, ended.durationMs, "ended call duration")
        assertTrue(ended.outgoing, "a row this device sent is outgoing")

        listOf(CallOutcome.Missed, CallOutcome.Declined, CallOutcome.Unanswered).forEach { outcome ->
            val item = CallHistory.item(entry(CallRecord(outcome, false, 0), sender = MARA))
            assertNull(item.durationMs, "$outcome duration")
        }
    }

    @Test
    fun `labels name the direction of a connected call and the outcome of any other`() {
        fun label(
            record: CallRecord,
            sender: String,
        ) = CallHistory.label(CallHistory.item(entry(record, sender)))

        assertEquals("Incoming voice call", label(CallRecord(CallOutcome.Ended, false, 1_000), MARA), "incoming")
        assertEquals("Outgoing video call", label(CallRecord(CallOutcome.Ended, true, 1_000), SELF), "outgoing")
        assertEquals("Missed voice call", label(CallRecord(CallOutcome.Missed, false), MARA), "missed")
        assertEquals("Declined video call", label(CallRecord(CallOutcome.Declined, true), MARA), "declined")
        assertEquals("Unanswered voice call", label(CallRecord(CallOutcome.Unanswered, false), SELF), "unanswered")
    }

    @Test
    fun `an unreadable body reads as an ended voice call and a titleless conversation shows the aci`() {
        val unreadable = entry(CallRecord(CallOutcome.Missed, false), MARA).let { it.copy(it.message.copy(body = "x")) }
        val untitled = CallHistory.item(entry(CallRecord(CallOutcome.Missed, false), MARA, mara.copy(title = null)))

        val item = CallHistory.item(unreadable)
        assertEquals(CallOutcome.Ended to false, item.outcome to item.video, "unreadable body")
        assertEquals(MARA, untitled.title, "untitled conversation")
    }

    @Test
    fun `items keep the store's newest-first order`() {
        val entries =
            listOf("b", "a", "c").map { id -> entry(CallRecord(CallOutcome.Missed, false, callId = id), MARA, id = id) }

        assertEquals(listOf("b", "a", "c"), CallHistory.items(entries).map { it.id }, "order")
    }

    @Test
    fun `the call policy refuses blocked contacts, message requests, groups and an unaccepted safety number`() {
        assertTrue(CallPolicy.canCall(mara), "a plain 1:1 chat")
        assertFalse(CallPolicy.canCall(mara.copy(blocked = true)), "blocked")
        assertFalse(CallPolicy.canCall(mara.copy(request = true)), "message request")
        assertFalse(CallPolicy.canCall(mara.copy(peerAci = null)), "no peer (a group)")
        assertFalse(CallPolicy.canCall(null), "not loaded")
        assertFalse(CallPolicy.canCall(mara, safetyNumberChanged = true), "unaccepted safety number")

        val blocked = CallHistory.item(entry(CallRecord(CallOutcome.Missed, false), MARA, mara.copy(blocked = true)))
        assertFalse(blocked.canCall, "a blocked contact's history row")
        val request = CallHistory.item(entry(CallRecord(CallOutcome.Missed, false), MARA, mara.copy(request = true)))
        assertFalse(request.canCall, "a message request's history row")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val MARA = "00000000-0000-4000-8000-0000000000b0"
    }
}
