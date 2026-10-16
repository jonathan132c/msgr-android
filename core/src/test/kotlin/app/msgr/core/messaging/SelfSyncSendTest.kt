package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.ReceiptType
import app.msgr.core.content.TypingAction
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import java.io.IOException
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
        MessageSender(
            phone.protocol,
            phone.http,
            logger,
            selfSync = SelfSync(OWN, 1, ownDevices::deviceIds, ownDevices::generation),
        )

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

    @Test
    fun `a forged own-aci PREKEY envelope under another identity builds no session and gets no sentSync`() {
        // An attacker sets up a real session with device 1, then the relay relabels its PREKEY envelope as coming
        // from own device 3 — and lists device 3 in GET /devices, registered under the attacker's registration id.
        val attacker = Party(ATTACKER, relay, clock)
        assertEquals(SendResult.Sent, attacker.sender.send(OWN, Content.Text(now, "hello"), now), "attacker send")
        val real = relay.drain(OWN, 1).single()
        assertEquals(EnvelopeType.PREKEY, real.type, "the attacker's first envelope")
        val forged = real.copy(sourceAci = OWN, sourceDeviceId = 3)
        relay.register(OWN, 3, attacker.protocol.localRegistrationId)

        val received = phone.receiver.process(forged)

        assertEquals(ReceiveResult.DecryptFailed(DecryptFailure.UntrustedIdentity), received, "forged envelope")
        assertEquals(null, phone.protocol.loadSession(SignalProtocolAddress(OWN, 3)), "session with the impostor")
        assertEquals(null, phone.protocol.getIdentity(SignalProtocolAddress(OWN, 3)), "identity row for the impostor")
        assertTrue("msgr.receive decrypt_failed" in phone.logger.lines, "log: ${phone.logger.lines}")

        ownDevices.refresh()
        relay.calls.clear()
        val result = sender.send(MARA, Content.Text(now, "secret"), now)

        assertEquals(SendResult.Sent, result, "send result")
        val targeted = relay.putsFrom(OWN, OWN).flatMap { batch -> batch.messages.map { it.destinationDeviceId } }
        assertTrue(3 !in targeted, "sync envelopes addressed device 3: $targeted (${calls()})")
        assertEquals(emptyList<IncomingEnvelope>(), relay.pending(OWN, 3), "the impostor device's mailbox")
    }

    @Test
    fun `a genuine sibling's PREKEY sync builds a session that the next send's sentSync reuses`() {
        val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        val tabletDevices = OwnDevices(DefaultDevicesClient(tablet.http))
        tabletDevices.refresh()
        val tabletSender =
            MessageSender(tablet.protocol, tablet.http, selfSync = SelfSync(OWN, 2, tabletDevices::deviceIds))
        assertEquals(SendResult.Sent, tabletSender.send(MARA, Content.Text(now, "from the tablet"), now), "tablet")
        val fromTablet = relay.pending(OWN, 1).single()
        assertEquals(EnvelopeType.PREKEY, fromTablet.type, "the tablet's first sync envelope")

        val received = phone.pump().single()

        assertTrue(received is ReceiveResult.Stored, "genuine sibling's sentSync: $received")
        ownDevices.refresh()
        now += 1_000
        relay.calls.clear()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "from the phone"), now), "phone send")
        assertEquals(emptyList<String>(), calls().filter { it.startsWith("GET /keys/$OWN") }, "own bundle fetches")
        assertEquals(listOf(2), relay.putsFrom(OWN, OWN).single().messages.map { it.destinationDeviceId }, "sync")
        val sync = decryptOnDevice2(tablet, relay.drain(OWN, 2).single())
        assertTrue(sync is Content.SentSync, "device 2 decrypted $sync")
    }

    @Test
    fun `one sibling whose bundle fetch fails does not block the sentSync to a sessioned sibling`() {
        val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "first"), now), "first send")
        relay.drain(OWN, 2)
        // A stale entry in the cached device list: device 4 was listed, then unlinked; GET /keys/{ownAci}/4 is 404.
        relay.register(OWN, 4, STALE_REGISTRATION_ID)
        ownDevices.refresh()
        relay.unregister(OWN, 4)
        now += 1_000
        relay.calls.clear()
        val second = Content.Text(now, "second")

        assertEquals(SendResult.Sent, sender.send(MARA, second, now), "second send")

        assertTrue("GET /keys/$OWN/4" in calls(), "device 4's bundle was asked for: ${calls()}")
        assertEquals(listOf(2), relay.putsFrom(OWN, OWN).single().messages.map { it.destinationDeviceId }, "sync")
        val sync = decryptOnDevice2(tablet, relay.drain(OWN, 2).single())
        assertEquals(ContentCodec.encodeJson(second), (sync as? Content.SentSync)?.content, "device 2 got $sync")
        assertTrue("msgr.send self_sync_failed" in logger.lines, "the failed sibling is logged: ${logger.lines}")
    }

    /**
     * Device 2 sessioned, then device 4 listed by GET /devices but serving no keys (GET /keys/{ownAci}/4 is 404), and
     * one send that asks for device 4's bundle and remembers it as unserved (MSGR-11.31).
     */
    private fun sendOnceWithUnservedDevice4(): Party {
        val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "first"), now), "first send")
        relay.register(OWN, 4, STALE_REGISTRATION_ID)
        ownDevices.refresh()
        relay.unregister(OWN, 4)
        now += 1_000
        relay.calls.clear()
        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "second"), now), "second send")
        val asked = calls().filter { it.startsWith("GET /keys/$OWN") }
        assertEquals(listOf("GET /keys/$OWN/4"), asked, "own bundle fetches on the second send")
        relay.drain(OWN, 2)
        now += 1_000
        relay.calls.clear()
        return tablet
    }

    @Test
    fun `a listed sibling that serves no keys is not asked again on the next send of the same listing`() {
        val tablet = sendOnceWithUnservedDevice4()
        val third = Content.Text(now, "third")

        assertEquals(SendResult.Sent, sender.send(MARA, third, now), "third send")

        val asked = calls().filter { it.startsWith("GET /keys/$OWN") }
        assertEquals(emptyList<String>(), asked, "own bundle fetches on the third send: ${calls()}")
        assertEquals(listOf(2), relay.putsFrom(OWN, OWN).single().messages.map { it.destinationDeviceId }, "sync")
        val sync = decryptOnDevice2(tablet, relay.drain(OWN, 2).single())
        assertEquals(ContentCodec.encodeJson(third), (sync as? Content.SentSync)?.content, "device 2 got $sync")
        assertEquals(
            "msgr.send self_sync_failed",
            logger.lines.last(),
            "the skipped sibling is logged: ${logger.lines}",
        )
    }

    @Test
    fun `after the next GET devices, even one listing the same ids, the sibling is asked again`() {
        sendOnceWithUnservedDevice4()
        // Device 4 finishes linking and uploads its keys; the next listing reads 1, 2, 4 again.
        Party(OWN, relay, clock, deviceId = 4, identity = ownIdentity)
        ownDevices.refresh()
        relay.calls.clear()

        assertEquals(SendResult.Sent, sender.send(MARA, Content.Text(now, "third"), now), "third send")

        val asked = calls().filter { it.startsWith("GET /keys/$OWN") }
        assertEquals(listOf("GET /keys/$OWN/4"), asked, "own bundle fetches after the new listing: ${calls()}")
        val targeted = relay.putsFrom(OWN, OWN).single().messages.map { it.destinationDeviceId }.sorted()
        assertEquals(listOf(2, 4), targeted, "sync envelope devices")
        assertEquals(1, relay.pending(OWN, 4).size, "device 4's mailbox")
    }

    @Test
    fun `a sibling whose bundle request got no answer at all is asked again on the next send`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        Party(OWN, relay, clock, deviceId = 4, identity = ownIdentity)
        ownDevices.refresh()
        var device4Offline = true
        val flaky =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse {
                    if (device4Offline && request.path == "/keys/$OWN/4") throw IOException("offline")
                    return phone.http.execute(request)
                }
            }
        val selfSync = SelfSync(OWN, 1, ownDevices::deviceIds, ownDevices::generation)
        val flakySender = MessageSender(phone.protocol, flaky, logger, selfSync = selfSync)
        assertEquals(SendResult.Sent, flakySender.send(MARA, Content.Text(now, "first"), now), "first send")
        device4Offline = false
        now += 1_000
        relay.calls.clear()

        assertEquals(SendResult.Sent, flakySender.send(MARA, Content.Text(now, "second"), now), "second send")

        val asked = calls().filter { it.startsWith("GET /keys/$OWN") }
        assertEquals(listOf("GET /keys/$OWN/4"), asked, "own bundle fetches on the second send: ${calls()}")
        val targeted = relay.putsFrom(OWN, OWN).single().messages.map { it.destinationDeviceId }.sorted()
        assertEquals(listOf(2, 4), targeted, "sync envelope devices")
    }

    private companion object {
        const val ATTACKER = "00000000-0000-4000-8000-0000000000e3"
        const val STALE_REGISTRATION_ID = 77
        const val T0 = 1_700_000_000_000L
        const val OWN = "00000000-0000-4000-8000-0000000000c1"
        const val MARA = "00000000-0000-4000-8000-0000000000d2"
    }
}
