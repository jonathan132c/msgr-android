package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.ReceiptType
import app.msgr.core.content.TypingAction
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import java.util.Base64

/**
 * Multi-device sending (MSGR-7.2-ANDROID AC4) over [FakeRelay]: with GET /devices listing devices 1 and 2, a text to
 * Mara is followed by ONE more batch, PUT /messages/{ownAci}, holding exactly one envelope — for device 2 — that device
 * 2's identity decrypts to a sentSync naming Mara and wrapping the original text document; with only device 1 there
 * is no self batch, and receipts are never synced.
 */
class SelfSyncSendTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val ownIdentity = IdentityKeyPair.generate()
    private val phone = Party(OWN, relay, clock, deviceId = 1, identity = ownIdentity)
    private val mara = Party(MARA, relay, clock)
    private val logger = RecordingLogger()
    private val ownDevices = OwnDevices(DefaultDevicesClient(phone.http))
    private val sender =
        MessageSender(phone.protocol, phone.http, logger, selfSync = SelfSync(OWN, 1, ownDevices::deviceIds))

    private fun calls(): List<String> = relay.calls.filter { it.callerAci == OWN }.map { "${it.method} ${it.path}" }

    /** Device 2's ciphertext from device 1 of this account, decrypted with device 2's own store. */
    private fun decryptOnDevice2(
        tablet: Party,
        envelope: IncomingEnvelope,
    ): Content {
        val cipher = SessionCipher(tablet.protocol, SignalProtocolAddress(OWN, 1))
        val bytes = Base64.getDecoder().decode(envelope.content)
        val padded =
            if (envelope.type == EnvelopeType.PREKEY) {
                cipher.decrypt(PreKeySignalMessage(bytes))
            } else {
                cipher.decrypt(SignalMessage(bytes))
            }
        return ContentCodec.decode(padded)
    }

    @Test
    fun `with devices 1 and 2, a text to Mara is followed by one sentSync batch for device 2 only`() {
        val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        relay.calls.clear()
        val text = Content.Text(now, "on my way")

        val result = sender.send(MARA, text, now)

        assertEquals(SendResult.Sent, result, "send result")
        val self = relay.putsFrom(OWN, OWN)
        assertEquals(1, self.size, "PUT /messages/$OWN batches: ${calls()}")
        assertEquals(listOf(2), self.single().messages.map { it.destinationDeviceId }, "sync envelope devices")
        assertEquals(now, self.single().timestamp, "sync batch timestamp")
        val order = calls().filter { it.startsWith("PUT /messages/") }
        assertEquals(listOf("PUT /messages/$MARA", "PUT /messages/$OWN"), order, "batch order: ${calls()}")
        assertEquals(emptyList<IncomingEnvelope>(), relay.pending(OWN, 1), "device 1 got its own copy")
        val delivered = relay.drain(OWN, 2).single()
        val decrypted = decryptOnDevice2(tablet, delivered)
        val sync = checkNotNull(decrypted as? Content.SentSync) { "device 2 decrypted $decrypted" }
        assertEquals(MARA, sync.destinationAci, "destinationAci")
        assertEquals(now, sync.timestamp, "sentSync timestamp")
        assertEquals(ContentCodec.encodeJson(text), sync.content, "wrapped document")
        assertEquals(text, ContentCodec.decodeJson(sync.content), "the wrapped text")
        assertEquals(1, mara.pump().size, "Mara's copy")
    }

    @Test
    fun `the second message reuses device 2's session and fetches no bundle`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "one"), now), "first send")
        now += 1_000
        relay.calls.clear()

        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "two"), now), "second send")

        assertEquals(listOf("PUT /messages/$MARA", "PUT /messages/$OWN"), calls(), "requests")
    }

    @Test
    fun `with only device 1, no self batch is issued`() {
        relay.calls.clear()

        val result = sender.send(MARA, Content.Text(now, "just us"), now)

        assertEquals(SendResult.Sent, result, "send result")
        assertEquals(emptyList<SubmitMessagesRequest>(), relay.putsFrom(OWN, OWN), "self batches: ${calls()}")
        assertEquals(listOf("GET /devices"), calls().filter { it.contains("devices") }, "device list reads")
    }

    @Test
    fun `receipts and typing are never synced`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "hi"), now), "text")
        relay.calls.clear()

        sender.send(MARA, Content.Receipt(ReceiptType.Read, listOf(now)), now)
        sender.send(MARA, Content.Typing(TypingAction.Started, now), now)

        val methods = relay.calls.filter { it.method == HttpMethod.PUT }.map { it.path }
        assertEquals(listOf("/messages/$MARA", "/messages/$MARA"), methods, "PUTs")
    }

    @Test
    fun `a failed sync never turns the peer's Sent into a failure`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "first"), now), "first")
        relay.scriptPutMessages({ HttpResponse(200, "{}") }, { FakeRelay.offline() })

        val result = sender.send(MARA, Content.Text(now + 1, "second"), now + 1)

        assertEquals(SendResult.Sent, result, "send result")
        assertTrue("msgr.send self_sync_failed" in logger.lines, "log: ${logger.lines}")
    }

    @Test
    fun `an own-aci device listed by GET devices whose identity key is not this account's gets no sentSync`() {
        // A relay that lists an extra own-aci device and serves its own identity key for it.
        Party(OWN, relay, clock, deviceId = 3, identity = IdentityKeyPair.generate())
        ownDevices.refresh()
        relay.calls.clear()

        val result = sender.send(MARA, Content.Text(now, "secret"), now)

        assertEquals(SendResult.Sent, result, "send result")
        assertEquals(emptyList<SubmitMessagesRequest>(), relay.putsFrom(OWN, OWN), "self batches: ${calls()}")
        assertEquals(emptyList<IncomingEnvelope>(), relay.pending(OWN, 3), "the impostor device's mailbox")
        assertEquals(null, phone.protocol.loadSession(SignalProtocolAddress(OWN, 3)), "session with the impostor")
        assertTrue("msgr.send self_sync_failed" in logger.lines, "log: ${logger.lines}")
    }

    @Test
    fun `a 409 missingDevices own-aci device whose identity key is not this account's gets no sentSync`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "first"), now), "first send")
        // The relay now adds device 3 (not in the cached device list) and answers the sync batch with a 409 for it.
        Party(OWN, relay, clock, deviceId = 3, identity = IdentityKeyPair.generate())
        relay.drain(OWN, 2)
        now += 1_000
        relay.calls.clear()

        val result = sender.send(MARA, Content.Text(now, "second"), now)

        assertEquals(SendResult.Sent, result, "send result")
        assertEquals(emptyList<IncomingEnvelope>(), relay.pending(OWN, 3), "the impostor device's mailbox")
        assertEquals(null, phone.protocol.loadSession(SignalProtocolAddress(OWN, 3)), "session with the impostor")
        assertTrue("msgr.send self_sync_failed" in logger.lines, "log: ${logger.lines}")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val OWN = "00000000-0000-4000-8000-0000000000c1"
        const val MARA = "00000000-0000-4000-8000-0000000000d2"
    }
}
