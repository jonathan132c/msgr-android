package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ReceiptType
import app.msgr.core.content.TypingAction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.InvalidMessageException
import org.signal.libsignal.protocol.InvalidVersionException
import org.signal.libsignal.protocol.LegacyMessageException
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import java.util.Base64

/**
 * MSGR-3.19-ANDROID: a typing indicator travels in an envelope tagged `typing` — msgr-server's wake decision for that
 * tag is none, so a recipient gets no alert push while the sender only types — and a `typing` envelope applies the
 * indicator whether its bytes are a PreKeySignalMessage or a SignalMessage. A typing document in an older peer's
 * prekey/ciphertext envelope still applies, and a message sent after typing keeps its prekey/ciphertext tag.
 * Real libsignal sessions over [FakeRelay] on a pinned clock; mailboxes are pumped explicitly, nothing sleeps.
 */
class TypingEnvelopeTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)

    /** True when [envelope]'s bytes are a PreKeySignalMessage (the session-opening form), false for a SignalMessage. */
    private fun isPreKeyForm(envelope: OutgoingEnvelope): Boolean = try {
        PreKeySignalMessage(Base64.getDecoder().decode(envelope.content))
        true
    } catch (_: InvalidMessageException) {
        false
    } catch (_: InvalidVersionException) {
        false
    } catch (_: LegacyMessageException) {
        false
    } catch (_: InvalidKeyException) {
        false
    }

    /** Every envelope alice posted to bob from PUT number [from] on. */
    private fun postedSince(from: Int): List<OutgoingEnvelope> = relay.putsFrom(ALICE, BOB).drop(from).flatMap {
        it.messages
    }

    /** Takes what waits for [party] and processes each envelope as if its sender had tagged it [type]. */
    private fun pumpAs(
        party: Party,
        type: String,
    ): List<ReceiveResult> = relay.drain(party.aci, party.deviceId).map { party.receiver.process(it.copy(type = type)) }

    /** Alice hears back from [parties], so her next envelope to each of them is a SignalMessage. */
    private fun settleSessions(vararg parties: Party) {
        parties.forEach { it.sender.send(ALICE, Content.Receipt(ReceiptType.Delivery, listOf(now)), now) }
        alice.pump()
    }

    @Test
    fun `typing started and stopped submit batches whose every item has type typing`() {
        val identity = IdentityKeyPair.generate()
        val relay = FakeRelay()
        val alice = Party(ALICE, relay, clock)
        val phone = Party(BOB, relay, clock, deviceId = 1, identity = identity)
        val tablet = Party(BOB, relay, clock, deviceId = 2, identity = identity)

        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        val fresh = relay.putsFrom(ALICE, BOB).flatMap { it.messages }
        assertEquals(listOf(1, 2), fresh.map { it.destinationDeviceId }.sorted(), "fresh batch devices")
        assertTrue(fresh.all { isPreKeyForm(it) }, "a fresh-session item is not a PreKeySignalMessage")
        assertEquals(listOf(EnvelopeType.TYPING, EnvelopeType.TYPING), fresh.map { it.type }, "fresh batch types")
        listOf(phone, tablet).forEach { device ->
            assertEquals(listOf(ReceiveResult.TypingUpdated), device.pump(), "device ${device.deviceId} processed")
            assertTrue(device.typing.isTyping(ALICE), "device ${device.deviceId} shows no indicator")
        }

        listOf(phone, tablet).forEach {
            it.sender.send(ALICE, Content.Receipt(ReceiptType.Delivery, listOf(now)), now)
        }
        alice.pump()
        val before = relay.putsFrom(ALICE, BOB).size
        now += 1_000
        alice.sender.send(BOB, Content.Typing(TypingAction.Stopped, now), now)
        val established = relay.putsFrom(ALICE, BOB).drop(before).flatMap { it.messages }
        assertEquals(listOf(1, 2), established.map { it.destinationDeviceId }.sorted(), "established batch devices")
        assertTrue(established.none { isPreKeyForm(it) }, "an established-session item is a PreKeySignalMessage")
        assertEquals(
            listOf(EnvelopeType.TYPING, EnvelopeType.TYPING),
            established.map { it.type },
            "established batch types",
        )
        listOf(phone, tablet).forEach { device ->
            assertEquals(listOf(ReceiveResult.TypingUpdated), device.pump(), "device ${device.deviceId} processed")
            assertFalse(device.typing.isTyping(ALICE), "device ${device.deviceId} still shows the indicator")
        }
    }

    @Test
    fun `a typing-typed prekey-form envelope applies the indicator`() {
        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        assertTrue(isPreKeyForm(postedSince(0).single()), "the first typing envelope is not a PreKeySignalMessage")

        val started = pumpAs(bob, EnvelopeType.TYPING)

        assertEquals(listOf(ReceiveResult.TypingUpdated), started, "a typing-typed PreKeySignalMessage processed")
        assertTrue(bob.typing.isTyping(ALICE), "no indicator after a typing-typed PreKeySignalMessage")

        alice.sender.send(BOB, Content.Typing(TypingAction.Stopped, now), now)
        assertTrue(isPreKeyForm(postedSince(1).single()), "an unanswered second envelope is not a PreKeySignalMessage")
        val stopped = pumpAs(bob, EnvelopeType.TYPING)
        assertEquals(listOf(ReceiveResult.TypingUpdated), stopped, "a typing-typed stopped processed")
        assertFalse(bob.typing.isTyping(ALICE), "indicator left on after stopped")
    }

    @Test
    fun `a typing-typed ciphertext-form envelope applies the indicator`() {
        alice.sender.send(BOB, Content.Receipt(ReceiptType.Delivery, listOf(now)), now)
        bob.pump()
        settleSessions(bob)

        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        assertFalse(isPreKeyForm(postedSince(1).single()), "an established-session envelope is a PreKeySignalMessage")
        val results = pumpAs(bob, EnvelopeType.TYPING)

        assertEquals(listOf(ReceiveResult.TypingUpdated), results, "a typing-typed SignalMessage processed")
        assertTrue(bob.typing.isTyping(ALICE), "no indicator after a typing-typed SignalMessage")
    }

    @Test
    fun `a typing document in a prekey or ciphertext envelope from an older peer still applies`() {
        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        val prekey = pumpAs(bob, EnvelopeType.PREKEY)
        assertEquals(listOf(ReceiveResult.TypingUpdated), prekey, "a prekey-typed typing document processed")
        assertTrue(bob.typing.isTyping(ALICE), "no indicator from a prekey-typed typing document")

        settleSessions(bob)
        alice.sender.send(BOB, Content.Typing(TypingAction.Stopped, now), now)
        assertFalse(isPreKeyForm(postedSince(1).single()), "an established-session envelope is a PreKeySignalMessage")
        val ciphertext = pumpAs(bob, EnvelopeType.CIPHERTEXT)
        assertEquals(listOf(ReceiveResult.TypingUpdated), ciphertext, "a ciphertext-typed typing document processed")
        assertFalse(bob.typing.isTyping(ALICE), "indicator left on after a ciphertext-typed stopped")

        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        assertEquals(listOf(ReceiveResult.TypingUpdated), pumpAs(bob, EnvelopeType.CIPHERTEXT), "a second started")
        assertTrue(bob.typing.isTyping(ALICE), "no indicator from a second ciphertext-typed started")
    }

    @Test
    fun `a text sent after typing is still prekey or ciphertext, never typing`() {
        val conversation = alice.messages.directConversation(BOB, now)
        bob.messages.directConversation(ALICE, now)
        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        bob.pump()

        val before = relay.putsFrom(ALICE, BOB).size
        alice.outbox.enqueue(conversation.id, "hello")
        alice.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val text = postedSince(before)
        assertEquals(1, text.size, "envelopes of the text: ${text.map { it.type }}")
        assertEquals(EnvelopeType.PREKEY, text.single().type, "the unanswered text's envelope type")
        assertTrue(bob.pump().first() is ReceiveResult.Stored, "bob did not store the text")
        alice.pump()

        now += 1_000
        val again = relay.putsFrom(ALICE, BOB).size
        alice.outbox.enqueue(conversation.id, "there")
        alice.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val second = postedSince(again)
        assertEquals(listOf(EnvelopeType.CIPHERTEXT), second.map { it.type }, "the answered text's envelope types")
    }

    /**
     * MSGR-22.1-ANDROID AC2 (c): the receive path, end to end — Mara's stored text clears HER entry in HER 1:1
     * conversation (MessageReceiver's clear(conversation, aci)), with the clock unmoved and no stopped sent.
     */
    @Test
    fun `an incoming text from the typer clears her 1-1 entry through the receive path`() {
        val conversation = alice.messages.directConversation(BOB, now)
        bob.messages.directConversation(ALICE, now)
        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        assertEquals(listOf(ReceiveResult.TypingUpdated), bob.pump(), "bob processed the typing")
        assertEquals(listOf(ALICE), bob.typing.typers(TypingScope.Direct(ALICE)), "bob's entry for alice")

        alice.outbox.enqueue(conversation.id, "Call me when you're free")
        alice.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())

        assertTrue(bob.pump().single() is ReceiveResult.Stored, "bob did not store the text")
        assertEquals(emptyList<String>(), bob.typing.typers(TypingScope.Direct(ALICE)), "bob's entry after the text")
        assertEquals(T0, now, "the clock moved")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ALICE = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b0"
    }
}
