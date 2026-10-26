package app.msgr.core.calls

import app.msgr.core.content.CallEndReason
import app.msgr.core.content.CallMessageType
import app.msgr.core.content.Content
import app.msgr.core.content.IceCandidate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-8.2-ANDROID AC1: the call state machine on a pinned clock. Every outgoing message is recorded by the sink, so
 * "exactly one hangup" is a count of what the machine actually sent; timeouts happen only on an explicit tick.
 */
class CallStateMachineTest {
    private var now = T0
    private val sent = mutableListOf<Pair<String, Content.Call>>()
    private val machine = CallStateMachine({ now }, { peer, call -> sent += peer to call })

    private fun offer(
        callId: String = CALL_ID,
        video: Boolean = false,
    ) = Content.Call(callId, CallMessageType.Offer, sdp = OFFER_SDP, video = video)

    private fun state() = machine.snapshot.value.state

    private fun sentOf(type: CallMessageType) = sent.filter { it.second.type == type }

    @Test
    fun `an offer while idle rings, and answer connects`() {
        val event = machine.onSignal(PEER, offer(video = true))

        assertTrue(event is CallEvent.Ringing, "offer while idle gave $event")
        assertEquals(OFFER_SDP, (event as CallEvent.Ringing).offerSdp, "the ringing event carries the offer's SDP")
        assertEquals(CallState.IncomingRinging, state(), "state after the offer")

        now += 4_000
        assertTrue(machine.answer(ANSWER_SDP), "answer() refused while ringing")
        assertEquals(CallState.Connected, state(), "state after answer()")
        val answer = sentOf(CallMessageType.Answer).single()
        assertEquals(PEER, answer.first, "the answer went to ${answer.first}")
        assertEquals(ANSWER_SDP, answer.second.sdp, "the answer's SDP")
        assertEquals(CALL_ID, answer.second.callId, "the answer's callId")
        assertEquals(
            listOf(
                CallTransition(CallState.Idle, CallState.IncomingRinging, TransitionReason.RemoteOffer, T0),
                CallTransition(
                    CallState.IncomingRinging,
                    CallState.Connected,
                    TransitionReason.LocalAnswer,
                    T0 + 4_000,
                ),
            ),
            machine.transitions,
            "recorded transitions",
        )
    }

    @Test
    fun `an offer while connected sends one busy and the state stays connected`() {
        machine.onSignal(PEER, offer())
        machine.answer(ANSWER_SDP)
        val transitionsBefore = machine.transitions

        val event = machine.onSignal(OTHER, offer(callId = "second-call"))

        assertEquals(CallEvent.BusySent, event, "second offer gave $event")
        assertEquals(CallState.Connected, state(), "state after the second offer")
        val busy = sentOf(CallMessageType.Busy)
        assertEquals(1, busy.size, "busy messages sent: $busy")
        assertEquals(OTHER to "second-call", busy.single().first to busy.single().second.callId, "busy addressed")
        assertEquals(transitionsBefore, machine.transitions, "a busy offer recorded a transition")
    }

    @Test
    fun `an offer while ringing out also gets busy`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = false)

        assertEquals(CallEvent.BusySent, machine.onSignal(OTHER, offer(callId = "x")), "offer while ringing out")
        assertEquals(CallState.OutgoingRinging, state(), "state after it")
    }

    @Test
    fun `hangup from the peer ends a connected call`() {
        machine.onSignal(PEER, offer())
        machine.answer(ANSWER_SDP)
        now += 65_000

        val event = machine.onSignal(PEER, Content.Call(CALL_ID, CallMessageType.Hangup, reason = CallEndReason.Normal))

        assertEquals(CallEvent.Ended(TransitionReason.RemoteHangup), event, "remote hangup gave $event")
        assertEquals(CallState.Ended, state(), "state after the remote hangup")
        val answered = sent.map { it.second }
        assertTrue(sentOf(CallMessageType.Hangup).isEmpty(), "a remote hangup was answered with $answered")
        assertEquals(
            CallRecord(CallOutcome.Ended, video = false, durationMs = 65_000, callId = CALL_ID),
            machine.snapshot.value.record(),
        )
    }

    @Test
    fun `hangup from this side ends a connected call and sends one hangup`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = false)
        machine.onSignal(PEER, Content.Call(CALL_ID, CallMessageType.Answer, sdp = ANSWER_SDP))
        assertEquals(CallState.Connected, state(), "state after the remote answer")

        assertTrue(machine.hangup(), "hangup() refused on a connected call")

        assertEquals(CallState.Ended, state(), "state after hangup()")
        val hangups = sentOf(CallMessageType.Hangup)
        assertEquals(1, hangups.size, "hangups sent: ${hangups.map { it.second }}")
        assertEquals(CallEndReason.Normal, hangups.single().second.reason, "hangup reason")
        assertEquals(TransitionReason.LocalHangup, machine.transitions.last().reason, "last transition")
        assertFalse(machine.hangup(), "a second hangup() on an ended call was accepted")
        assertEquals(1, sentOf(CallMessageType.Hangup).size, "a second hangup was sent")
    }

    @Test
    fun `an outgoing call unanswered for 60 s ends on timeout with exactly one hangup`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = true)

        now += CallStateMachine.RING_TIMEOUT_MS - 1
        assertFalse(machine.tick(), "the call timed out at 59.999 s")
        assertEquals(CallState.OutgoingRinging, state(), "state just before the timeout")

        now += 1
        assertTrue(machine.tick(), "the call did not time out at 60 s")
        now += 5_000
        assertFalse(machine.tick(), "a later tick ended the call again")

        assertEquals(CallState.Ended, state(), "state after the timeout")
        assertEquals(TransitionReason.Timeout, machine.snapshot.value.endReason, "end reason")
        val hangups = sentOf(CallMessageType.Hangup)
        assertEquals(1, hangups.size, "hangups sent: ${hangups.map { it.second }}")
        assertEquals(CallEndReason.Timeout, hangups.single().second.reason, "hangup reason")
        assertEquals(
            CallTransition(CallState.OutgoingRinging, CallState.Ended, TransitionReason.Timeout, T0 + 60_000),
            machine.transitions.last(),
            "timeout transition",
        )
    }

    @Test
    fun `an incoming call that rings out is missed and sends nothing`() {
        machine.onSignal(PEER, offer())
        now += CallStateMachine.RING_TIMEOUT_MS

        assertTrue(machine.tick(), "the incoming call did not ring out")
        assertEquals(CallState.Ended, state(), "state after ringing out")
        assertTrue(sent.isEmpty(), "ringing out sent ${sent.map { it.second }}")
        assertEquals(
            CallRecord(CallOutcome.Missed, video = false, callId = CALL_ID),
            machine.snapshot.value.record(),
            "the record",
        )
    }

    /** MSGR-8.7-ANDROID: a declined call is its own history outcome (before it, the record said Missed). */
    @Test
    fun `decline sends one hangup with reason declined and records a declined call`() {
        machine.onSignal(PEER, offer())

        assertTrue(machine.decline(), "decline() refused while ringing")

        assertEquals(CallEndReason.Declined, sentOf(CallMessageType.Hangup).single().second.reason, "hangup reason")
        assertEquals(TransitionReason.Declined, machine.snapshot.value.endReason, "end reason")
        assertEquals(
            CallRecord(CallOutcome.Declined, video = false, callId = CALL_ID),
            machine.snapshot.value.record(),
            "a declined call's record",
        )
    }

    /**
     * MSGR-8.7-ANDROID: an outgoing call that never connected — rang out, or cancelled by this side — is unanswered,
     * with no duration (before it, the record was an ended call of 0:00), and keeps its callId.
     */
    @Test
    fun `an outgoing call that never connected records an unanswered call with its callId`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = true)
        now += CallStateMachine.RING_TIMEOUT_MS
        machine.tick()

        assertEquals(
            CallRecord(CallOutcome.Unanswered, video = true, callId = CALL_ID),
            machine.snapshot.value.record(),
            "a rung-out outgoing call's record",
        )

        machine.startOutgoing(PEER, "cancelled", OFFER_SDP, video = false)
        now += 2_000
        machine.hangup()
        assertEquals(
            CallRecord(CallOutcome.Unanswered, video = false, callId = "cancelled"),
            machine.snapshot.value.record(),
            "a cancelled outgoing call's record",
        )
    }

    /**
     * MSGR-8.7-ANDROID: the return-to-call banner follows inProgress. Ringing (either way) and connected show it; the
     * ring timeout running out hides it — a timer expiry, with no user action.
     */
    @Test
    fun `return to call is offered while ringing and connected and ends when the ring times out`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = false)
        assertTrue(machine.snapshot.value.inProgress, "outgoing ringing: ${machine.snapshot.value.state}")
        now += CallStateMachine.RING_TIMEOUT_MS - 1
        machine.tick()
        assertTrue(machine.snapshot.value.inProgress, "just before the timeout: ${machine.snapshot.value.state}")

        now += 1
        assertTrue(machine.tick(), "the ring did not time out")
        assertFalse(machine.snapshot.value.inProgress, "after the timeout: ${machine.snapshot.value.state}")

        machine.onSignal(PEER, offer(callId = "incoming"))
        assertTrue(machine.snapshot.value.inProgress, "incoming ringing: ${machine.snapshot.value.state}")
        machine.answer(ANSWER_SDP)
        assertTrue(machine.snapshot.value.inProgress, "connected: ${machine.snapshot.value.state}")
    }

    /** MSGR-8.7-ANDROID: an explicit end — this side's Leave or the peer's hangup — hides the banner at once. */
    @Test
    fun `return to call ends with an explicit hangup on either side`() {
        machine.onSignal(PEER, offer())
        machine.answer(ANSWER_SDP)
        assertTrue(machine.hangup(), "hangup() refused")
        assertFalse(machine.snapshot.value.inProgress, "after this side's hangup: ${machine.snapshot.value.state}")

        machine.startOutgoing(PEER, "second", OFFER_SDP, video = false)
        machine.onSignal(PEER, Content.Call("second", CallMessageType.Answer, sdp = ANSWER_SDP))
        machine.onSignal(PEER, Content.Call("second", CallMessageType.Hangup, reason = CallEndReason.Normal))
        assertFalse(machine.snapshot.value.inProgress, "after the peer's hangup: ${machine.snapshot.value.state}")
        assertEquals(0L, now - T0, "no time passed: the end was explicit, not a timeout")
    }

    @Test
    fun `busy from the callee ends the outgoing call without a hangup`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = false)

        val event = machine.onSignal(PEER, Content.Call(CALL_ID, CallMessageType.Busy))

        assertEquals(CallEvent.Ended(TransitionReason.RemoteBusy), event, "busy gave $event")
        assertTrue(sentOf(CallMessageType.Hangup).isEmpty(), "busy was answered with a hangup")
    }

    @Test
    fun `signaling for another call or from another peer is ignored`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = false)

        val wrongId = machine.onSignal(PEER, Content.Call("other", CallMessageType.Answer, sdp = ANSWER_SDP))
        val wrongPeer = machine.onSignal(OTHER, Content.Call(CALL_ID, CallMessageType.Hangup))

        assertEquals(CallEvent.Ignored, wrongId, "answer for another callId")
        assertEquals(CallEvent.Ignored, wrongPeer, "hangup from another peer")
        assertEquals(CallState.OutgoingRinging, state(), "state after ignored signaling")
    }

    @Test
    fun `remote candidates pass through and local ones are sent for the current call only`() {
        val candidates = listOf(IceCandidate("0", 0, "candidate:1 1 udp 1 192.0.2.1 5000 typ relay"))
        assertFalse(machine.sendCandidates(candidates), "candidates were sent with no call")

        machine.onSignal(PEER, offer())
        val event = machine.onSignal(PEER, Content.Call(CALL_ID, CallMessageType.Ice, candidates = candidates))

        assertEquals(candidates, (event as? CallEvent.RemoteCandidates)?.candidates, "ice gave $event")
        assertTrue(machine.sendCandidates(candidates), "candidates refused while ringing")
        assertEquals(candidates, sentOf(CallMessageType.Ice).single().second.candidates, "sent candidates")
    }

    @Test
    fun `a new call can start once the previous one ended`() {
        machine.startOutgoing(PEER, CALL_ID, OFFER_SDP, video = false)
        machine.hangup()

        assertTrue(machine.startOutgoing(OTHER, "next", OFFER_SDP, video = false), "a second call was refused")
        assertFalse(machine.startOutgoing(PEER, "third", OFFER_SDP, video = false), "a call during a call started")
        assertEquals(CallState.OutgoingRinging, state(), "state of the second call")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val CALL_ID = "3f2b8c1e-call"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
        const val OFFER_SDP = "v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\na=fingerprint:sha-256 AB:CD\r\n"
        const val ANSWER_SDP = "v=0\r\no=- 3 4 IN IP4 127.0.0.1\r\na=fingerprint:sha-256 EF:01\r\n"
    }
}
