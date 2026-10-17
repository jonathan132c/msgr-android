package app.msgr.core.calls

import app.msgr.core.content.CallMessageType
import app.msgr.core.content.Content
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.SignalProtocolAddress
import java.util.Base64

/**
 * MSGR-8.2-ANDROID AC2: an outgoing offer between two in-memory parties over [FakeRelay] — real libsignal sessions,
 * the real MessageSender and MessageReceiver. The offer is the FIRST message between them, so it rides a
 * PreKeySignalMessage under envelope type `call`; the answer rides a SignalMessage under the same type.
 */
class CallSignalingTwoPartyTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)

    private fun posted() = relay.putsFrom(ALICE, BOB).flatMap { it.messages }

    @Test
    fun `an offer is posted as a call envelope, decrypts at the peer, and its SDP never reaches the relay`() {
        alice.messages.directConversation(BOB, now)
        bob.messages.directConversation(ALICE, now)
        val offer = Content.Call(CALL_ID, CallMessageType.Offer, sdp = OFFER_SDP, video = true)

        val result = CallSignaling(alice.sender, clock).send(BOB, offer)

        assertEquals(SendResult.Sent, result, "the offer send")
        val envelope = posted().single()
        assertEquals(EnvelopeType.CALL, envelope.type, "posted envelope type")
        val wire = Base64.getDecoder().decode(envelope.content)
        val text = String(wire, Charsets.ISO_8859_1)
        assertFalse("a=fingerprint" in text, "the posted content bytes carry the DTLS fingerprint")
        assertFalse(
            relay.calls.any { "a=fingerprint" in it.request.jsonBody.orEmpty() },
            "a request body carried the fingerprint",
        )

        val received = bob.pump().single()
        val signal = received as? ReceiveResult.CallSignal
        assertEquals(ALICE, signal?.peerAci, "bob processed the offer as $received")
        assertEquals(CallMessageType.Offer, signal?.call?.type, "decrypted call type")
        assertEquals(OFFER_SDP, signal?.call?.sdp, "decrypted SDP")
        assertTrue(signal?.call?.video == true, "decrypted video flag")
        val conversation = checkNotNull(bob.messages.findDirectConversation(ALICE)) { "bob's chat with alice is gone" }
        val stored = bob.messages.messages(conversation.id)
        assertTrue(stored.isEmpty(), "signaling stored rows: $stored")
    }

    @Test
    fun `the answer comes back on the established session, also as a call envelope`() {
        alice.messages.directConversation(BOB, now)
        bob.messages.directConversation(ALICE, now)
        val aliceSignaling = CallSignaling(alice.sender, clock)
        val bobSignaling = CallSignaling(bob.sender, clock)
        val aliceMachine = CallStateMachine(clock, { peer, call -> aliceSignaling.send(peer, call) })
        val bobMachine = CallStateMachine(clock, { peer, call -> bobSignaling.send(peer, call) })

        aliceMachine.startOutgoing(BOB, CALL_ID, OFFER_SDP, video = false)
        val offer = bob.pump().single() as ReceiveResult.CallSignal
        assertTrue(bobMachine.onSignal(offer.peerAci, offer.call) is CallEvent.Ringing, "bob is not ringing")
        bobMachine.answer(ANSWER_SDP)
        val answer = alice.pump().single() as ReceiveResult.CallSignal
        val event = aliceMachine.onSignal(answer.peerAci, answer.call)

        assertEquals(ANSWER_SDP, (event as? CallEvent.Answered)?.answerSdp, "alice got $event")
        assertEquals(CallState.Connected, aliceMachine.snapshot.value.state, "alice's state")
        assertEquals(CallState.Connected, bobMachine.snapshot.value.state, "bob's state")
        val answerEnvelope = relay.putsFrom(BOB, ALICE).flatMap { it.messages }.single()
        assertEquals(EnvelopeType.CALL, answerEnvelope.type, "answer envelope type")
    }

    @Test
    fun `a stranger's offer is ignored and never rings`() {
        alice.messages.directConversation(BOB, now)

        CallSignaling(alice.sender, clock).send(BOB, Content.Call(CALL_ID, CallMessageType.Offer, sdp = OFFER_SDP))

        val received = bob.pump().single()
        assertEquals(ReceiveResult.Ignored, received, "bob processed a stranger's offer as $received")
        assertEquals(null, bob.messages.findDirectConversation(ALICE), "a stranger's offer opened a conversation")
    }

    /**
     * bob, whose key alice VERIFIED, reinstalls with a new identity key and writes to alice: she stores the message,
     * and bob stays flagged until she accepts the new key (as in SafetyNumberChangeTest). Returns the re-keyed bob.
     */
    private fun flaggedBob(): Party {
        alice.messages.directConversation(BOB, now)
        bob.messages.directConversation(ALICE, now)
        alice.sender.send(BOB, Content.Text(now, "hi"), now)
        bob.pump()
        bob.sender.send(ALICE, Content.Text(now, "hello"), now)
        alice.pump()
        val oldKey = checkNotNull(alice.protocol.getIdentity(SignalProtocolAddress(BOB, 1))).serialize()
        assertTrue(alice.protocol.setVerified(BOB, oldKey, true), "alice could not verify bob's key on record")
        now += 60_000
        val newBob = Party(BOB, relay, clock)
        newBob.messages.directConversation(ALICE, now)
        assertEquals(SendResult.Sent, newBob.sender.send(ALICE, Content.Text(now, "new phone"), now), "re-keyed send")
        val results = alice.pump()
        assertTrue(results.single() is ReceiveResult.Stored, "alice processed the re-keyed message as $results")
        assertTrue(alice.protocol.isFlagged(BOB), "bob's changed key was not left flagged")
        return newBob
    }

    @Test
    fun `an offer from a peer whose verified safety number changed is ignored and never rings`() {
        val newBob = flaggedBob()

        CallSignaling(newBob.sender, clock).send(ALICE, Content.Call(CALL_ID, CallMessageType.Offer, sdp = OFFER_SDP))

        val received = alice.pump().single()
        assertEquals(ReceiveResult.Ignored, received, "alice processed a flagged peer's offer as $received")
        assertTrue(
            alice.logger.lines.contains("msgr.receive call_offer_changed_key_ignored"),
            "lines: ${alice.logger.lines}",
        )
    }

    @Test
    fun `a hangup from a flagged peer still reaches the call, so a call in progress can end`() {
        val newBob = flaggedBob()

        CallSignaling(newBob.sender, clock).send(ALICE, Content.Call(CALL_ID, CallMessageType.Hangup))

        val received = alice.pump().single()
        val signal = received as? ReceiveResult.CallSignal
        assertEquals(CallMessageType.Hangup, signal?.call?.type, "alice processed a flagged peer's hangup as $received")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ALICE = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val BOB = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val CALL_ID = "9b1c2d3e-call"
        const val OFFER_SDP =
            "v=0\r\no=- 4611731400430051336 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
                "a=fingerprint:sha-256 19:E2:1C:3B:4B:9F:81:E6:B8:5C:F4:A5:A8:D8:73:04:BB:05:2F:70:9F:04\r\n"
        const val ANSWER_SDP = "v=0\r\no=- 2 2 IN IP4 127.0.0.1\r\na=fingerprint:sha-256 AA:BB\r\n"
    }
}
