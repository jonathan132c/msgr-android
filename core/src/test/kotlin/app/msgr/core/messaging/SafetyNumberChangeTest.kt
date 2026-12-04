package app.msgr.core.messaging

import app.msgr.core.content.Content
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress

/**
 * MSGR-2.6-ANDROID AC3 on the two-party harness: bob re-registers with a NEW identity key and writes to alice. The
 * receiver must notice the change from the key on record before and after the decrypt — libsignal's own saveIdentity
 * reports nothing by then, because the TOFU store already rewrote the row inside isTrustedIdentity(RECEIVING).
 */
class SafetyNumberChangeTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)

    private val bobAddress = SignalProtocolAddress(BOB, 1)

    /** alice and bob exchange one message each way, so alice has a conversation and bob's first key on record. */
    private fun converse(): String {
        val conversation = alice.messages.directConversation(BOB, now)
        alice.outbox.enqueue(conversation.id, "hi")
        alice.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        bob.pump()
        alice.pump()
        now += 1_000
        val reply = bob.messages.directConversation(ALICE, now)
        bob.outbox.enqueue(reply.id, "hello")
        bob.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        alice.pump()
        return conversation.id
    }

    /** bob reinstalls (a new identity key, same account) and sends alice [body]; returns what alice did with it. */
    private fun rekeyedBobSends(body: String): Pair<Party, List<IncomingEnvelope>> {
        now += 60_000
        val newBob = Party(BOB, relay, clock)
        val conversation = newBob.messages.directConversation(ALICE, now)
        newBob.outbox.enqueue(conversation.id, body)
        newBob.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        return newBob to relay.drain(ALICE, 1)
    }

    private fun aliceSends(): SendResult = alice.sender.send(BOB, Content.Text(now, "are you there?"), now)

    private fun kinds(id: String): List<MessageKind> = alice.messages.messages(id).map { it.kind }

    @Test
    fun `a verified contact's new key stores the notice above the message, clears verified and blocks sending`() {
        val conversationId = converse()
        val oldKey = checkNotNull(alice.protocol.getIdentity(bobAddress)).serialize()
        assertTrue(alice.protocol.setVerified(BOB, oldKey, true), "alice could not verify bob's key on record")

        val (newBob, envelopes) = rekeyedBobSends("new phone")
        val results = envelopes.map { alice.receiver.process(it) }

        assertTrue(results.single() is ReceiveResult.Stored, "alice processed the re-keyed message as $results")
        val newKey = checkNotNull(alice.protocol.getIdentity(bobAddress)).serialize()
        assertNotEquals(oldKey.toList(), newKey.toList(), "bob's key on record did not change")
        val rows = alice.messages.messages(conversationId)
        assertEquals(
            listOf(MessageKind.Text, MessageKind.Text, MessageKind.SafetyNumberChange, MessageKind.Text),
            rows.map { it.kind },
            "alice's rows",
        )
        assertEquals("new phone", rows.last().body, "the notice must sit just above the triggering message")
        assertEquals(null, rows[2].body, "the notice carries no body")
        assertFalse(alice.protocol.isVerified(BOB), "verified survived bob's key change")
        assertTrue(alice.protocol.isFlagged(BOB), "a verified contact's new key was accepted without the user")
        assertTrue(alice.logger.lines.contains("msgr.receive identity_changed"), "lines: ${alice.logger.lines}")

        assertEquals(SendFailure.UntrustedIdentity, aliceSends(), "alice sent to bob's unaccepted key")

        assertTrue(alice.protocol.acceptIdentity(BOB, newKey), "accepting bob's new key was refused")
        assertFalse(alice.protocol.isFlagged(BOB), "bob still flagged after accept")
        assertFalse(alice.protocol.isVerified(BOB), "accepting a new key must not verify it")
        assertEquals(SendResult.Sent, aliceSends(), "alice still cannot send after accepting")
        val bobGot = newBob.pump()
        assertTrue(bobGot.any { it is ReceiveResult.Stored }, "re-keyed bob processed alice's sends as $bobGot")
    }

    /**
     * MSGR-30.2-ANDROID AC2, the change-notice path: the notice row is the write that makes :app's chat list and
     * header re-read (ConversationDao re-derives `verified` on it), so by the time it is written the peer must already
     * read unverified — else the re-read would keep the verified badge on a key the user never verified.
     */
    @Test
    fun `MSGR-30_2 a verified contact's change notice is written only after verified reads false`() {
        converse()
        val oldKey = checkNotNull(alice.protocol.getIdentity(bobAddress)).serialize()
        assertTrue(alice.protocol.setVerified(BOB, oldKey, true), "alice could not verify bob's key on record")
        val verifiedAtNotice = mutableListOf<Boolean>()
        val watched =
            object : MessageStore by alice.messages {
                override fun insertMessage(
                    row: MessageRow,
                    incoming: Boolean,
                    envelopeGuid: String?,
                ): Boolean {
                    if (row.kind == MessageKind.SafetyNumberChange) verifiedAtNotice += alice.protocol.isVerified(BOB)
                    return alice.messages.insertMessage(row, incoming, envelopeGuid)
                }
            }
        val receiver =
            MessageReceiver(
                alice.protocol,
                alice.protocol,
                watched,
                alice.sender,
                TypingState(clock),
                object : MessagingPrefs {},
                ALICE,
                clock,
            )

        val (_, envelopes) = rekeyedBobSends("new phone")
        val results = envelopes.map { receiver.process(it) }

        assertTrue(results.single() is ReceiveResult.Stored, "alice processed the re-keyed message as $results")
        assertEquals(listOf(false), verifiedAtNotice, "verified as read when each change notice was written")
        assertFalse(alice.protocol.isVerified(BOB), "the badge's source still reads verified after the key change")
        assertTrue(alice.protocol.isFlagged(BOB), "the new key was accepted without the user")
    }

    @Test
    fun `an unverified contact's new key stores the notice and keeps sending working`() {
        val conversationId = converse()

        val (_, envelopes) = rekeyedBobSends("new phone")
        envelopes.forEach { alice.receiver.process(it) }

        assertEquals(
            listOf(MessageKind.Text, MessageKind.Text, MessageKind.SafetyNumberChange, MessageKind.Text),
            kinds(conversationId),
            "alice's rows",
        )
        assertFalse(alice.protocol.isFlagged(BOB), "an unverified contact's new key was left blocking sends")
        assertEquals(SendResult.Sent, aliceSends(), "alice cannot send to an unverified contact after a key change")
    }

    /** bob writes from a NEW device id [deviceId] carrying [identity]; returns the envelopes alice got. */
    private fun bobDeviceSends(
        deviceId: Int,
        identity: IdentityKeyPair,
        body: String,
    ): List<IncomingEnvelope> {
        now += 60_000
        val device = Party(BOB, relay, clock, deviceId = deviceId, identity = identity)
        device.outbox.enqueue(device.messages.directConversation(ALICE, now).id, body)
        device.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        return relay.drain(ALICE, 1)
    }

    @Test
    fun `a verified contact on a new device id with a different key stores the notice`() {
        val conversationId = converse()
        val oldKey = checkNotNull(alice.protocol.getIdentity(bobAddress)).serialize()
        assertTrue(alice.protocol.setVerified(BOB, oldKey, true), "alice could not verify bob's key on record")

        val results = bobDeviceSends(2, IdentityKeyPair.generate(), "other device").map { alice.receiver.process(it) }

        assertTrue(results.single() is ReceiveResult.Stored, "alice processed the new device's message as $results")
        val newKey = checkNotNull(alice.protocol.getIdentity(SignalProtocolAddress(BOB, 2))).serialize()
        assertNotEquals(oldKey.toList(), newKey.toList(), "the new device did not carry a different key")
        assertEquals(
            listOf(MessageKind.Text, MessageKind.Text, MessageKind.SafetyNumberChange, MessageKind.Text),
            kinds(conversationId),
            "alice's rows",
        )
        assertFalse(alice.protocol.isVerified(BOB), "verified survived a device with a different key")
    }

    @Test
    fun `a new device id sharing the account key stores no notice`() {
        val conversationId = converse()

        bobDeviceSends(2, bob.protocol.identityKeyPair, "linked device").forEach { alice.receiver.process(it) }

        assertEquals(
            listOf(MessageKind.Text, MessageKind.Text, MessageKind.Text),
            kinds(conversationId),
            "alice's rows",
        )
    }

    @Test
    fun `a first message from a contact's non-primary device stores no notice`() {
        val results = bobDeviceSends(2, IdentityKeyPair.generate(), "hello").map { alice.receiver.process(it) }

        assertTrue(results.single() is ReceiveResult.Stored, "alice processed the first message as $results")
        val conversation = checkNotNull(alice.messages.findDirectConversation(BOB))
        assertEquals(listOf(MessageKind.Text), kinds(conversation.id), "trust on first use stays silent")
    }

    @Test
    fun `the notice is neither the preview nor unread`() {
        val conversationId = converse()
        val before = checkNotNull(alice.messages.conversation(conversationId))

        val (_, envelopes) = rekeyedBobSends("new phone")
        envelopes.forEach { alice.receiver.process(it) }

        val after = checkNotNull(alice.messages.conversation(conversationId))
        assertEquals("new phone", after.previewText, "preview after the key change")
        assertEquals(before.unreadCount + 1, after.unreadCount, "only the message counts as unread")
    }

    @Test
    fun `an unchanged key stores no notice`() {
        val conversationId = converse()
        now += 1_000
        val reply = bob.messages.directConversation(ALICE, now)
        bob.outbox.enqueue(reply.id, "again")
        bob.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        alice.pump()

        assertFalse(MessageKind.SafetyNumberChange in kinds(conversationId), "rows: ${kinds(conversationId)}")
    }

    @Test
    fun `a replayed envelope does not store a second notice`() {
        val conversationId = converse()
        val (_, envelopes) = rekeyedBobSends("new phone")
        envelopes.forEach { alice.receiver.process(it) }

        val replayed = envelopes.map { alice.receiver.process(it) }

        assertTrue(replayed.all { it is ReceiveResult.DecryptFailed }, "the replay was processed as $replayed")
        val notices = kinds(conversationId).count { it == MessageKind.SafetyNumberChange }
        assertEquals(1, notices, "notices after a replay: ${kinds(conversationId)}")
    }

    @Test
    fun `a key change lands in the existing conversation and never opens a second one`() {
        val carol = Party(CAROL, relay, clock)
        val toAlice = carol.messages.directConversation(ALICE, now)
        carol.outbox.enqueue(toAlice.id, "hello")
        carol.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val first = relay.drain(ALICE, 1).map { alice.receiver.process(it) }
        assertTrue(first.single() is ReceiveResult.Stored, "carol's first message: $first")
        val existing = alice.messages.findDirectConversation(CAROL)
        now += 60_000
        val newCarol = Party(CAROL, relay, clock)
        newCarol.outbox.enqueue(newCarol.messages.directConversation(ALICE, now).id, "again")
        newCarol.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())

        relay.drain(ALICE, 1).forEach { alice.receiver.process(it) }

        val conversation = checkNotNull(alice.messages.findDirectConversation(CAROL))
        assertEquals(existing?.id, conversation.id, "a second conversation was created")
        assertEquals(
            listOf(MessageKind.Text, MessageKind.SafetyNumberChange, MessageKind.Text),
            alice.messages.messages(conversation.id).map { it.kind },
            "carol's conversation",
        )
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ALICE = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b0"
        const val CAROL = "00000000-0000-4000-8000-0000000000c3"
    }
}
