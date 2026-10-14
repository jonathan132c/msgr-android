package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.Quote
import app.msgr.core.content.ReceiptType
import app.msgr.core.content.TypingAction
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import java.util.Base64

/**
 * Two parties end to end over [FakeRelay] (MSGR-3.6-ANDROID AC1 and AC3): real libsignal sessions, the real
 * sender, receiver and outbox, in-memory stores and a pinned clock. Mailboxes are pumped explicitly, in the order a
 * live exchange would deliver them — libsignal keeps sending PreKeySignalMessages until the initiator has heard back.
 */
class TwoPartyMessagingTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)

    private fun bytes(base64: String): ByteArray = Base64.getDecoder().decode(base64)

    private fun ByteArray.containsSequence(needle: ByteArray): Boolean = (0..size - needle.size).any { start ->
        needle.indices.all { this[start + it] == needle[it] }
    }

    /**
     * This party already has a chat with Alice: her first message is not a message request (MSGR-5.6-ANDROID), so
     * it is acknowledged with receipts at once.
     */
    private fun Party.acceptsAlice() {
        messages.directConversation(ALICE, now)
    }

    /** Runs the outbox at its first attempt time (+1 s after enqueue), when a just-queued message is sent. */
    private fun Party.sendQueued() {
        outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
    }

    /** What one AC1 exchange put on the wire. */
    private class Exchange(
        val hi: MessageRow,
        val there: MessageRow,
        val posted: List<OutgoingEnvelope>,
    )

    /**
     * One AC1 exchange between two fresh parties over a fresh relay: A sends "hi", B's receipt comes back, then A
     * sends "there". Every clause except the bare "hi" check is asserted here, on every exchange.
     */
    private fun exchangeHiThere(): Exchange {
        now = T0
        val relay = FakeRelay()
        val alice = Party(ALICE, relay, clock)
        val bob = Party(BOB, relay, clock)
        val conversation = alice.messages.directConversation(BOB, now)
        bob.acceptsAlice()

        val hi = alice.outbox.enqueue(conversation.id, "hi")
        alice.sendQueued()
        val bobGot = bob.pump()
        assertTrue(bobGot.single() is ReceiveResult.Stored, "bob processed 'hi' as $bobGot")
        val aliceGot = alice.pump()
        assertEquals(listOf(ReceiveResult.StatusAdvanced(1)), aliceGot, "alice processed bob's receipt as $aliceGot")

        now += 1_000
        val there = alice.outbox.enqueue(conversation.id, "there")
        alice.sendQueued()
        bob.pump()
        alice.pump()

        val posted = relay.putsFrom(ALICE, BOB).flatMap { it.messages }
        assertEquals(2, posted.size, "alice posted ${posted.size} envelopes")
        assertEquals(EnvelopeType.PREKEY, posted[0].type, "first envelope type")
        assertEquals(EnvelopeType.CIPHERTEXT, posted[1].type, "second envelope type")
        listOf(hi to "hi", there to "there").zip(posted).forEach { (sent, envelope) ->
            val wire = bytes(envelope.content)
            val document = ContentCodec.encode(Content.Text(sent.first.sentAt, sent.second))
            assertFalse(wire.containsSequence(document), "envelope carries the padded '${sent.second}' document")
            val token = "\"body\":\"${sent.second}\"".toByteArray()
            assertFalse(wire.containsSequence(token), "envelope carries the body token of '${sent.second}'")
            assertFalse(wire.containsSequence("there".toByteArray()), "envelope carries 'there'")
        }

        val bobConversation = bob.messages.directConversation(ALICE, now)
        val bodies = bob.messages.messages(bobConversation.id).map { it.body }
        assertEquals(listOf("hi", "there"), bodies, "bob's rows")
        val statuses = alice.messages.messages(conversation.id).map { it.status }
        assertEquals(listOf(MessageStatus.Delivered, MessageStatus.Delivered), statuses, "alice's rows")
        assertTrue(alice.messages.outbox(hi.id) == null && alice.messages.outbox(there.id) == null, "outbox not empty")
        return Exchange(hi, there, posted)
    }

    /**
     * AC1, every clause literally — including "neither content decodes to bytes containing 'hi'". The bare 2-byte
     * "hi" is the one clause a CORRECT implementation does not meet on every run: a ~1.8 KB PQXDH ciphertext holds a
     * given byte pair by chance in ~3% of fresh sessions. So the exchange is repeated with fresh keys (bounded,
     * [HI_EXCHANGES]) until one run's wire is clear of "hi", and the clause is asserted on that run. That is still a
     * proof, not a retry-until-green: a plaintext leak puts "hi" on the wire in EVERY run, so all of them fail; a
     * correct client fails all of them with probability ~0.03^[HI_EXCHANGES].
     */
    @Test
    fun `hi then there - prekey then ciphertext, no plaintext on the wire, both delivered and read in order`() {
        val hiBytes = "hi".toByteArray()
        val runs = mutableListOf<Exchange>()
        var clear: Exchange? = null
        while (clear == null && runs.size < HI_EXCHANGES) {
            val run = exchangeHiThere()
            runs += run
            if (run.posted.none { bytes(it.content).containsSequence(hiBytes) }) clear = run
        }

        val proven = checkNotNull(clear) { "every one of ${runs.size} exchanges put the bytes \"hi\" on the wire" }
        proven.posted.forEach {
            val wire = bytes(it.content)
            assertFalse(wire.containsSequence(hiBytes), "envelope ${it.type} carries 'hi'")
            assertFalse(wire.containsSequence("there".toByteArray()), "envelope ${it.type} carries 'there'")
        }
    }

    @Test
    fun `no message body ever reaches the logger`() {
        val conversation = alice.messages.directConversation(BOB, now)
        alice.outbox.enqueue(conversation.id, "secret words")
        alice.sendQueued()
        bob.pump()
        alice.pump()
        relay.scriptPutMessages({ FakeRelay.offline() })
        alice.outbox.enqueue(conversation.id, "more secret words")
        alice.sendQueued()

        val lines = alice.logger.lines + bob.logger.lines
        assertTrue(lines.isNotEmpty(), "nothing was logged, so this proves nothing")
        lines.forEach { assertFalse("secret" in it, "a log line carries a body: $it") }
    }

    @Test
    fun `a quoted reply carries the quoted text and timestamp`() {
        val bobConversation = bob.messages.directConversation(ALICE, now)
        val original = bob.outbox.enqueue(bobConversation.id, "Did the draft agreement come through?")
        bob.sendQueued()
        alice.pump()
        bob.pump()

        now += 60_000
        val aliceConversation = alice.messages.directConversation(BOB, now)
        val quote = Quote(original.sentAt, BOB, "Did the draft agreement come through?")
        alice.outbox.enqueue(aliceConversation.id, "Yes, reading it now.", quote)
        alice.sendQueued()
        bob.pump()

        val reply = bob.messages.messages(bobConversation.id).single { it.senderAci == ALICE }
        assertEquals("Did the draft agreement come through?", reply.quote?.text, "quoted text")
        assertEquals(original.sentAt, reply.quote?.timestamp, "quoted timestamp")
        assertEquals(BOB, reply.quote?.authorAci, "quoted author")
    }

    @Test
    fun `a read receipt after a delivery makes the row read, and a late delivery leaves it read`() {
        val conversation = alice.messages.directConversation(BOB, now)
        bob.acceptsAlice()
        val sent = alice.outbox.enqueue(conversation.id, "hello")
        alice.sendQueued()
        bob.pump()
        alice.pump()
        assertEquals(MessageStatus.Delivered, alice.messages.message(sent.id)?.status, "after the delivery receipt")

        bob.sender.send(ALICE, Content.Receipt(ReceiptType.Read, listOf(sent.sentAt)), now)
        alice.pump()
        assertEquals(MessageStatus.Read, alice.messages.message(sent.id)?.status, "after the read receipt")

        bob.sender.send(ALICE, Content.Receipt(ReceiptType.Delivery, listOf(sent.sentAt)), now)
        val late = alice.pump()
        assertEquals(listOf(ReceiveResult.StatusAdvanced(0)), late, "late delivery processed as $late")
        assertEquals(MessageStatus.Read, alice.messages.message(sent.id)?.status, "after a late delivery receipt")
    }

    /**
     * MSGR-11.18-ANDROID: a receipt names this device's own messages, so from an account with no conversation it can
     * name none — it must not add an empty conversation to the chat list.
     */
    @Test
    fun `a receipt from someone with no conversation creates none and advances nothing`() {
        alice.sender.send(BOB, Content.Receipt(ReceiptType.Delivery, listOf(now)), now)

        val results = bob.pump()

        assertEquals(listOf(ReceiveResult.StatusAdvanced(0)), results, "bob processed the receipt as $results")
        val created = bob.messages.findDirectConversation(ALICE)
        assertNull(created, "a receipt created conversation ${created?.id}")
    }

    @Test
    fun `a message to an on-screen conversation is read at once and the sender hears so`() {
        val bobConversation = bob.messages.directConversation(ALICE, now)
        bob.onScreen = bobConversation.id
        val sent = alice.outbox.enqueue(alice.messages.directConversation(BOB, now).id, "hello")
        alice.sendQueued()

        bob.pump()
        alice.pump()

        assertEquals(MessageStatus.Read, alice.messages.message(sent.id)?.status, "alice's row")
        val row = bob.messages.messages(bobConversation.id).single()
        assertEquals(MessageStatus.Read, row.status, "bob's row")
        assertEquals(0, bob.messages.conversation(bobConversation.id)?.unreadCount, "bob's unread count")
    }

    @Test
    fun `with read receipts off an on-screen message is read locally but no read receipt is sent`() {
        val quietBob = Party(
            CAROL,
            relay,
            clock,
            prefs = object : MessagingPrefs {
                override fun readReceipts() = false
            },
        )
        val conversation = quietBob.messages.directConversation(ALICE, now)
        quietBob.onScreen = conversation.id
        val sent = alice.outbox.enqueue(alice.messages.directConversation(CAROL, now).id, "hello")
        alice.sendQueued()

        quietBob.pump()
        alice.pump()

        assertEquals(MessageStatus.Delivered, alice.messages.message(sent.id)?.status, "alice's row")
        val receipts = relay.putsFrom(CAROL, ALICE)
        assertEquals(1, receipts.size, "carol sent ${receipts.size} receipts")
        assertEquals(MessageStatus.Read, quietBob.messages.messages(conversation.id).single().status, "carol's row")
    }

    /** Posts [json] from alice to bob as MessageSender would, so the receiver sees a document it cannot read. */
    private fun postRaw(json: String) {
        val address = SignalProtocolAddress(BOB, 1)
        val cipher = SessionCipher(alice.protocol, address)
        val message = cipher.encrypt(ContentCodec.pad(json.toByteArray()))
        val envelope =
            OutgoingEnvelope(
                destinationDeviceId = 1,
                destinationRegistrationId = cipher.remoteRegistrationId,
                type = EnvelopeType.CIPHERTEXT,
                content = Base64.getEncoder().encodeToString(message.serialize()),
            )
        val body = MessagingJson.encodeToString(SubmitMessagesRequest(now, listOf(envelope)))
        val request = HttpRequest(HttpMethod.PUT, "/messages/$BOB", body, authenticated = true)
        val status = alice.http.execute(request).status
        assertEquals(200, status, "raw post answered $status")
    }

    @Test
    fun `an unknown kind is stored as Unsupported, a timer update sets the timer, typing sets the flag`() {
        val aliceConversation = alice.messages.directConversation(BOB, now)
        bob.acceptsAlice()
        alice.outbox.enqueue(aliceConversation.id, "hi")
        alice.sendQueued()
        bob.pump()
        alice.pump()

        alice.sender.send(BOB, Content.TimerUpdate(now, 604_800), now)
        alice.sender.send(BOB, Content.Typing(TypingAction.Started, now), now)
        alice.sender.send(BOB, Content.SentSync(BOB, now, """{"v":1,"kind":"text","timestamp":1,"body":"x"}"""), now)
        now += 5
        postRaw("""{"v":1,"kind":"hologram","timestamp":$now}""")
        val results = bob.pump()

        assertEquals(ReceiveResult.TimerUpdated, results[0], "timer update processed as ${results[0]}")
        assertEquals(ReceiveResult.TypingUpdated, results[1], "typing processed as ${results[1]}")
        assertEquals(ReceiveResult.Ignored, results[2], "a sentSync from another account processed as ${results[2]}")
        assertTrue(results[3] is ReceiveResult.Unsupported, "unknown kind processed as ${results[3]}")
        val bobConversation = checkNotNull(bob.messages.conversation(bob.messages.directConversation(ALICE, now).id))
        assertEquals(604_800, bobConversation.expireTimerSeconds, "bob's timer")
        assertTrue(bob.typing.isTyping(ALICE), "alice is not typing at bob")
        val rows = bob.messages.messages(bobConversation.id)
        assertEquals("604800", rows.single { it.kind == MessageKind.TimerUpdate }.body, "timer row body")
        val unsupported = rows.single { it.kind == MessageKind.Unsupported }
        assertEquals(now, unsupported.sentAt, "unsupported row sent_at")
        assertEquals(MessageKind.UNSUPPORTED_TEXT, bobConversation.previewText, "bob's preview")
    }

    private fun pointer(
        contentType: String,
        durationMs: Long? = null,
        viewOnce: Boolean = false,
    ) = app.msgr.core.content.AttachmentPointer(
        attachmentId = "att-${contentType.replace('/', '_')}-$viewOnce",
        key = ByteArray(32) { 1 },
        nonce = ByteArray(12) { 2 },
        digest = ByteArray(32) { 3 },
        size = 2_048,
        contentType = contentType,
        durationMs = durationMs,
        viewOnce = viewOnce,
    )

    @Test
    fun `received attachments are stored Pending as voice, view-once or attachment rows and acknowledged`() {
        val aliceConversation = alice.messages.directConversation(BOB, now)
        bob.acceptsAlice()
        alice.outbox.enqueue(aliceConversation.id, "hi")
        alice.sendQueued()
        bob.pump()
        alice.pump()
        val before = relay.putsFrom(BOB, ALICE).size

        val documents =
            listOf(
                Content.Attachment(now + 1, listOf(pointer("audio/mp4", durationMs = 3_000))),
                Content.Attachment(now + 2, listOf(pointer("image/jpeg", viewOnce = true))),
                Content.Attachment(
                    now + 3,
                    listOf(pointer("image/jpeg"), pointer("image/png")),
                    expireTimerSeconds = 60,
                ),
            )
        documents.forEach { alice.sender.send(BOB, it, it.timestamp) }
        val results = bob.pump()

        assertTrue(results.all { it is ReceiveResult.Stored }, "attachments processed as $results")
        val rows = results.map { checkNotNull(bob.messages.message((it as ReceiveResult.Stored).messageId)) }
        assertEquals(
            listOf(MessageKind.Voice, MessageKind.ViewOnce, MessageKind.Attachment),
            rows.map { it.kind },
            "row kinds",
        )
        assertEquals("3000", rows[0].body, "voice row body is its duration")
        assertEquals(documents.map { it.attachments }, rows.map { r -> r.attachments.map { it.pointer } }, "pointers")
        val states = rows.flatMap { it.attachments }.map { it.state }
        assertTrue(states.all { it == AttachmentState.Pending }, "states $states")
        // MSGR-5.2-ANDROID: an incoming timed row keeps its timer but starts no countdown until it is first read.
        assertNull(rows[2].expireAt, "expire_at of an unread timed attachment")
        assertEquals(60, rows[2].expireTimerSeconds, "timer of a timed attachment")
        assertEquals(rows.map { it.id }, bob.messages.pendingDownloads().map { it.id }, "pending downloads")
        assertEquals(3, relay.putsFrom(BOB, ALICE).size - before, "delivery receipts bob sent")

        alice.sender.send(BOB, documents[0], documents[0].timestamp)
        assertEquals(listOf(ReceiveResult.Duplicate), bob.pump(), "a repeated voice note")
    }

    /** MSGR-11.18-ANDROID: a timer is a setting of an existing conversation, so from a stranger it creates none. */
    @Test
    fun `a timer update from someone with no conversation creates none and is ignored`() {
        alice.sender.send(BOB, Content.TimerUpdate(now, 604_800), now)

        val results = bob.pump()

        assertEquals(listOf(ReceiveResult.Ignored), results, "bob processed the timer update as $results")
        val created = bob.messages.findDirectConversation(ALICE)
        assertNull(created, "a timer update created conversation ${created?.id}")
    }

    /**
     * MSGR-11.18-ANDROID: an unreadable document from a stranger is still never dropped, but the conversation it
     * opens is a message request, not a chat at the top of the main list.
     */
    @Test
    fun `an unreadable document from someone with no conversation is kept in a message request`() {
        // Settle the session both ways without giving bob a conversation: a receipt there, a typing flag back.
        alice.sender.send(BOB, Content.Receipt(ReceiptType.Delivery, listOf(now)), now)
        bob.pump()
        bob.sender.send(ALICE, Content.Typing(TypingAction.Started, now), now)
        alice.pump()
        assertNull(bob.messages.findDirectConversation(ALICE), "the session set-up created a conversation")

        now += 5
        postRaw("""{"v":1,"kind":"hologram","timestamp":$now}""")
        val results = bob.pump()

        assertTrue(results.single() is ReceiveResult.Unsupported, "unknown kind processed as $results")
        val conversation = checkNotNull(bob.messages.findDirectConversation(ALICE)) { "the row has no conversation" }
        assertTrue(conversation.request, "the stranger's conversation is not a message request")
        val row = bob.messages.messages(conversation.id).single()
        assertEquals(MessageKind.Unsupported, row.kind, "stored row kind")
    }

    @Test
    fun `an unreadable document from a known peer stays in that conversation, which is not a request`() {
        val known = bob.messages.directConversation(ALICE, now)
        alice.sender.send(BOB, Content.Receipt(ReceiptType.Delivery, listOf(now)), now)
        bob.pump()
        bob.sender.send(ALICE, Content.Typing(TypingAction.Started, now), now)
        alice.pump()

        now += 5
        postRaw("""{"v":1,"kind":"hologram","timestamp":$now}""")
        val results = bob.pump()

        assertTrue(results.single() is ReceiveResult.Unsupported, "unknown kind processed as $results")
        val after = checkNotNull(bob.messages.conversation(known.id))
        assertFalse(after.request, "an existing conversation became a request")
        assertEquals(1, bob.messages.messages(known.id).size, "rows in the known conversation")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L

        /** Fresh-key AC1 exchanges tried before "hi" on every wire counts as a leak. */
        const val HI_EXCHANGES = 8
        const val ALICE = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b0"
        const val CAROL = "00000000-0000-4000-8000-0000000000c0"
    }
}
