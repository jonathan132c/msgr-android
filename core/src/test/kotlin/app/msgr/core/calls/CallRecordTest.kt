package app.msgr.core.calls

import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-8.7-ANDROID: the call record is the Calls tab's history record. It carries the callId, reads bodies stored
 * before it (no callId), and is stored once per call however often a terminal callback stores it.
 */
class CallRecordTest {
    @Test
    fun `a record round-trips its callId and every outcome`() {
        CallOutcome.entries.forEach { outcome ->
            val record = CallRecord(outcome, video = true, durationMs = 7_000, callId = CALL_ID)
            assertEquals(record, CallRecord.fromBody(record.toBody()), "round trip of ${record.toBody()}")
        }
    }

    @Test
    fun `a body stored before MSGR-8_7 still reads, with no callId`() {
        val legacy = """{"outcome":"missed","video":false,"durationMs":0}"""

        assertEquals(CallRecord(CallOutcome.Missed, video = false), CallRecord.fromBody(legacy), "legacy body")
        assertEquals(legacy, CallRecord(CallOutcome.Missed, video = false).toBody(), "a record without a callId")
    }

    @Test
    fun `an unknown outcome or a non-string callId is not a record or no callId`() {
        assertNull(CallRecord.fromBody("""{"outcome":"later","video":false,"durationMs":0}"""), "unknown outcome")
        val numeric = CallRecord.fromBody("""{"outcome":"ended","video":false,"durationMs":5,"callId":7}""")
        assertEquals(CallRecord(CallOutcome.Ended, false, 5), numeric, "numeric callId")
    }

    @Test
    fun `the summary names declined and unanswered calls`() {
        assertEquals("Declined voice call", CallRecord(CallOutcome.Declined, video = false).summary(), "declined")
        assertEquals("Unanswered video call", CallRecord(CallOutcome.Unanswered, video = true).summary(), "unanswered")
        assertEquals("Missed video call", CallRecord(CallOutcome.Missed, video = true).summary(), "missed")
        assertEquals("Voice call · 1:05", CallRecord(CallOutcome.Ended, false, 65_000).summary(), "ended")
    }

    /**
     * The persistent half of "one record per call": the runtime's in-memory guard dies with the process, and a record
     * stored again after a restart can carry another startedAt (the clock, when the snapshot lost it). Before
     * MSGR-8.7-ANDROID the row id was random, so this stored two rows; now the callId-derived id refuses the second.
     */
    @Test
    fun `storing one callId twice with different start times keeps one row`() {
        val store = InMemoryMessageStore()
        val record = CallRecord(CallOutcome.Ended, video = false, durationMs = 30_000, callId = CALL_ID)

        val first = CallRecord.store(store, PEER, SELF, outgoing = false, record, T0, T0 + 31_000)
        val second = CallRecord.store(store, PEER, SELF, outgoing = false, record, T0 + 90_000, T0 + 90_000)

        assertNotNull(first, "the first store was refused")
        assertNull(second, "the second store of $CALL_ID was accepted")
        val rows = store.messages(checkNotNull(first).conversationId).filter { it.kind == MessageKind.Call }
        assertEquals(listOf(first.id), rows.map { it.id }, "call rows")
        assertEquals("call-$PEER:$CALL_ID", first.id, "row id")
    }

    /**
     * MSGR-11.45-ANDROID: the callId of an incoming call is the remote caller's choice. Before the row id was scoped to
     * the peer, a second peer reusing (or guessing) another conversation's callId had its call refused as that
     * conversation's duplicate — one peer could suppress another's history record.
     */
    @Test
    fun `the same callId from two different peers stores two rows`() {
        val store = InMemoryMessageStore()
        val record = CallRecord(CallOutcome.Missed, video = false, callId = CALL_ID)

        val fromPeer = CallRecord.store(store, PEER, SELF, outgoing = false, record, T0, T0 + 1)
        val fromOther = CallRecord.store(store, OTHER, SELF, outgoing = false, record, T0, T0 + 1)

        assertNotNull(fromPeer, "the first peer's call was refused")
        assertNotNull(fromOther, "the second peer's call with the same callId was refused as a duplicate")
        val history = store.callHistory(10)
        assertEquals(2, history.size, "history rows ${history.map { it.message.id }}")
        val peers = history.map { it.conversation.peerAci }.toSet()
        assertEquals(setOf(PEER, OTHER), peers, "history peers $peers")
    }

    @Test
    fun `records without a callId still get distinct random ids`() {
        val legacy = CallRecord(CallOutcome.Missed, video = false)

        val ids = setOf(CallRecord.rowId(legacy, PEER), CallRecord.rowId(legacy, PEER))

        assertEquals(2, ids.size, "ids $ids")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val CALL_ID = "8b0f3c2a-1d4e-4f5a-9b6c-7d8e9f0a1b2c"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
    }
}
