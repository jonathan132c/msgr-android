package app.msgr.core.live

import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.EnvelopeProcessor
import app.msgr.core.messaging.EnvelopeReceiver
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-3.7-ANDROID AC2 with real libsignal: one envelope delivered over the socket AND by GET /messages is stored
 * once, acknowledged on both paths, and decrypted once. Every [app.msgr.core.messaging.MessageReceiver.process] call
 * begins with exactly one SessionCipher.decrypt, so counting receiver calls counts decrypts — and a second decrypt of
 * the same ciphertext would surface as a quarantined DecryptFailed(Duplicate), which is asserted absent.
 */
class LiveDeliveryDedupTest {
    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)
    private val decrypts = mutableListOf<ReceiveResult>()
    private val counting = EnvelopeReceiver { envelope -> bob.receiver.process(envelope).also { decrypts += it } }
    private val processor = EnvelopeProcessor(counting, bob.messages, clock)
    private val process: (IncomingEnvelope) -> EnvelopeOutcome = processor::process

    /** Alice sends "hi"; returns the envelope now waiting in Bob's mailbox. */
    private fun aliceSendsHi(): IncomingEnvelope {
        val conversation = alice.messages.directConversation(BOB, now)
        alice.outbox.enqueue(conversation.id, "hi")
        alice.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        return relay.pending(BOB, bob.deviceId).single()
    }

    /** A socket whose ack frames are recorded by the relay (which keeps the envelope, as a racing GET would see it). */
    private fun socketClient(): Pair<WebSocketClient, FakeLiveSocketFactory> {
        val factory = FakeLiveSocketFactory()
        val client = WebSocketClient(factory, process, FakeScheduler(), ReconnectBackoff { 0.5 })
        client.start()
        factory.last.listener.onOpen()
        return client to factory
    }

    private fun bobConversationRows(): Int {
        val conversation = bob.messages.directConversation(ALICE, now)
        return bob.messages.messages(conversation.id).size
    }

    private fun deletesOf(guid: String): Int = relay.calls.count {
        it.callerAci == BOB && it.method == HttpMethod.DELETE && it.path == "/messages/$guid"
    }

    @Test
    fun `the same guid over the socket and then GET messages is stored once, acked on both paths, decrypted once`() {
        val envelope = aliceSendsHi()
        val (_, factory) = socketClient()

        factory.last.listener.onFrame(relay.frameOf(envelope))
        factory.last.sent.forEach { relay.recordSocketAck(BOB, bob.deviceId, it) }
        val drained = MailboxFetcher(bob.http, process, clock).drain()

        assertEquals(1, bobConversationRows(), "messages rows in bob's conversation")
        assertEquals(listOf("""{"ack":"${envelope.guid}"}"""), relay.socketAcks.map { it.second }, "socket ack frames")
        assertEquals(1, deletesOf(envelope.guid), "DELETE /messages/${envelope.guid} calls")
        assertEquals(DrainResult.Drained(1), drained, "drain result")
        assertEquals(1, decrypts.size, "decrypts (receiver calls): $decrypts")
        assertTrue(decrypts.single() is ReceiveResult.Stored, "the one decrypt stored the text: $decrypts")
        assertFalse(bob.messages.isQuarantined(envelope.guid), "a second decrypt quarantined the guid")
        assertTrue(relay.pending(BOB, bob.deviceId).isEmpty(), "the envelope is still on the relay")
    }

    @Test
    fun `the same guid by GET messages first and then over the socket is still decrypted once and acked twice`() {
        val envelope = aliceSendsHi()
        val (_, factory) = socketClient()

        MailboxFetcher(bob.http, process, clock).drain()
        factory.last.listener.onFrame(relay.frameOf(envelope))

        assertEquals(1, bobConversationRows(), "messages rows")
        assertEquals(listOf("""{"ack":"${envelope.guid}"}"""), factory.last.sent, "socket ack frames")
        assertEquals(1, deletesOf(envelope.guid), "DELETE calls")
        assertEquals(1, decrypts.size, "decrypts: $decrypts")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ALICE = "00000000-0000-4000-8000-00000000000a"
        const val BOB = "00000000-0000-4000-8000-00000000000b"
    }
}
