package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress

/**
 * The 409 / 410 repair-and-retry-once rule (MSGR-3.6-ANDROID AC2), against [FakeRelay]'s device checks: a 409
 * fetches bundles for missingDevices (archiving extraDevices), a 410 archives staleDevices and refetches them, the
 * batch is retried once, and a second failure is a [SendFailure] with no third PUT.
 */
class DeviceMismatchRetryTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val bobIdentity = IdentityKeyPair.generate()
    private val alice = Party(ALICE, relay, clock)
    private val bob1 =
        Party(BOB, relay, clock, deviceId = 1, identity = bobIdentity).also {
            // Bob already chats with Alice, so her first message is no request and his receipt completes her session.
            it.messages.directConversation(ALICE, now)
        }

    private fun puts() = relay.calls.filter { it.method == HttpMethod.PUT && it.path == "/messages/$BOB" }

    private fun send(body: String): SendResult = alice.sender.send(BOB, Content.Text(now, body), now)

    /** Alice has a session with bob's device 1 only, and bob has since added device 2. */
    private fun sessionWithDevice1ThenDevice2Appears(): Party {
        assertEquals(SendResult.Sent, send("first"), "first send")
        bob1.pump()
        alice.pump()
        now += 1_000
        return Party(BOB, relay, clock, deviceId = 2, identity = bobIdentity).also { relay.calls.clear() }
    }

    @Test
    fun `a 409 for missing device 2 fetches its bundle and the retry addresses devices 1 and 2`() {
        val bob2 = sessionWithDevice1ThenDevice2Appears()

        val result = send("second")

        assertEquals(SendResult.Sent, result, "send result")
        val calls = relay.calls.map { it.toString() }
        assertEquals("PUT /messages/$BOB from $ALICE.1", calls[0], "first request: $calls")
        assertEquals("GET /keys/$BOB/2 from $ALICE.1", calls[1], "request after the 409: $calls")
        val batches = relay.putsFrom(ALICE, BOB)
        assertEquals(listOf(1), batches[0].messages.map { it.destinationDeviceId }, "first batch devices")
        assertEquals(listOf(1, 2), batches[1].messages.map { it.destinationDeviceId }, "retried batch devices")
        assertEquals(EnvelopeType.PREKEY, batches[1].messages.single { it.destinationDeviceId == 2 }.type, "device 2")
        assertTrue(bob2.pump().single() is ReceiveResult.Stored, "device 2 could not read the retried message")
        assertTrue(bob1.pump().single() is ReceiveResult.Stored, "device 1 could not read the retried message")
    }

    @Test
    fun `an extra device in a 409 is archived and left out of the retry`() {
        val bob2 = sessionWithDevice1ThenDevice2Appears()
        assertEquals(SendResult.Sent, send("reaches both"), "send to both devices")
        bob2.pump()
        now += 1_000
        relay.unregister(BOB, 2)
        relay.calls.clear()

        val result = send("device 2 is gone")

        assertEquals(SendResult.Sent, result, "send result")
        val batches = relay.putsFrom(ALICE, BOB)
        assertEquals(listOf(1, 2), batches[0].messages.map { it.destinationDeviceId }, "batch before the 409")
        assertEquals(listOf(1), batches[1].messages.map { it.destinationDeviceId }, "retried batch")
        val archived = alice.protocol.loadSession(SignalProtocolAddress(BOB, 2))?.hasSenderChain()
        assertEquals(false, archived, "device 2's session still encrypts")
    }

    @Test
    fun `a 410 for stale device 1 archives its session, refetches it and retries with a prekey envelope`() {
        assertEquals(SendResult.Sent, send("first"), "first send")
        bob1.pump()
        alice.pump()
        relay.calls.clear()
        now += 1_000
        relay.scriptPutMessages({ FakeRelay.staleDevices(listOf(1)) })

        val result = send("after reinstall")

        assertEquals(SendResult.Sent, result, "send result")
        val calls = relay.calls.map { it.toString() }
        assertEquals("PUT /messages/$BOB from $ALICE.1", calls[0], "first request: $calls")
        assertEquals("GET /keys/$BOB/1 from $ALICE.1", calls[1], "request after the 410: $calls")
        val batches = relay.putsFrom(ALICE, BOB)
        assertEquals(EnvelopeType.CIPHERTEXT, batches[0].messages.single().type, "envelope before the 410")
        val retried = batches[1].messages.single()
        assertEquals(1, retried.destinationDeviceId, "retried device")
        assertEquals(EnvelopeType.PREKEY, retried.type, "retried envelope for device 1")
        assertTrue(bob1.pump().single() is ReceiveResult.Stored, "device 1 could not read the retried message")
    }

    @Test
    fun `a second 409 is a send failure and no third attempt is made`() {
        sessionWithDevice1ThenDevice2Appears()
        val missing2 = { FakeRelay.mismatch(listOf(2), emptyList()) }
        relay.scriptPutMessages(missing2, missing2)

        val result = send("never lands")

        assertEquals(SendFailure.Rejected(409), result, "send result")
        assertEquals(2, puts().size, "PUT /messages sent ${puts().size} times")
    }

    @Test
    fun `a second 410 is a send failure and no third attempt is made`() {
        assertEquals(SendResult.Sent, send("first"), "first send")
        relay.calls.clear()
        relay.scriptPutMessages({ FakeRelay.staleDevices(listOf(1)) }, { FakeRelay.staleDevices(listOf(1)) })

        val result = send("never lands")

        assertEquals(SendFailure.Rejected(410), result, "send result")
        assertEquals(2, puts().size, "PUT /messages sent ${puts().size} times")
    }

    @Test
    fun `no answer at all is NetworkUnavailable`() {
        relay.scriptPutMessages({ FakeRelay.offline() })

        val result = send("offline")

        assertEquals(SendFailure.NetworkUnavailable, result, "send result")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ALICE = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b0"
    }
}
