package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.ReceiptType
import app.msgr.core.content.TypingAction
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.ProfileKeyShare
import app.msgr.core.registration.HttpMethod
import app.msgr.core.screenshots.InMemoryScreenshotPolicyStore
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
 * Note to Self (MSGR-3.20-ANDROID) over [FakeRelay]: a text addressed to this account's own aci. Before the fix the
 * sender fetched GET /keys/{ownAci}/(every device), built at most a session with THIS device (which it never encrypts
 * for) and refused its own empty batch as [SendFailure.InvalidResponse], so the outbox failed every Note to Self
 * message. A single-device account now stores it as sent with no request; with a linked sibling the only request is
 * the sentSync batch to that sibling.
 */
class SelfNoteSendTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val ownIdentity = IdentityKeyPair.generate()
    private val phone = Party(OWN, relay, clock, deviceId = 1, identity = ownIdentity)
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

    @Test
    fun `on a single-device account a text to the own aci is Sent with no PUT messages`() {
        ownDevices.refresh()
        relay.calls.clear()

        val result = sender.send(OWN, Content.Text(now, "milk, eggs"), now)

        assertEquals(SendResult.Sent, result, "self send result (requests: ${calls()}, log: ${logger.lines})")
        assertEquals(emptyList<String>(), calls(), "requests for a single-device Note to Self")
        assertTrue("msgr.send send_self_local" in logger.lines, "log: ${logger.lines}")
    }

    @Test
    fun `with the device list not yet read a text to the own aci is Sent after only the device listing`() {
        relay.calls.clear()

        val result = sender.send(OWN, Content.Text(now, "before GET devices"), now)

        assertEquals(SendResult.Sent, result, "self send result (requests: ${calls()})")
        // OwnDevices reads GET /devices on first use (as for any synced send); no key fetch and no batch follow.
        assertEquals(listOf("GET /devices"), calls(), "requests")
    }

    @Test
    fun `the outbox marks a Note to Self text Sent on its first attempt and shares no profile key with itself`() {
        ownDevices.refresh()
        val asked = mutableListOf<String>()
        val keys =
            object : ProfileKeyShare {
                override fun keyFor(peerAci: String): ProfileKey? = null.also { asked += "keyFor $peerAci" }

                override fun shared(peerAci: String) {
                    asked += "shared $peerAci"
                }
            }
        val outbox = Outbox(phone.messages, sender, OWN, clock, InMemoryScreenshotPolicyStore(), keys)
        val conversation = phone.messages.directConversation(OWN, now)
        val row = outbox.enqueue(conversation.id, "remember the keys")
        now += Outbox.ATTEMPT_AT_MS.first()

        val next = outbox.runDue(now)

        val stored = phone.messages.message(row.id)
        assertEquals(MessageStatus.Sent, stored?.status, "stored row after attempt 1 (log: ${logger.lines})")
        assertEquals(null, next, "outbox left after attempt 1")
        assertEquals("remember the keys", stored?.body, "stored body")
        assertEquals(emptyList<String>(), asked, "profile-key share calls for the own aci")
    }

    @Test
    fun `with a linked sibling the only request is one sentSync batch to that sibling naming the own aci`() {
        val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        relay.calls.clear()
        val text = Content.Text(now, "note for both devices")

        val result = sender.send(OWN, text, now)

        assertEquals(SendResult.Sent, result, "self send result (requests: ${calls()})")
        val puts = calls().filter { it.startsWith("PUT ") }
        assertEquals(listOf("PUT /messages/$OWN"), puts, "PUT requests: ${calls()}")
        val batch = relay.putsFrom(OWN, OWN).single()
        assertEquals(listOf(2), batch.messages.map { it.destinationDeviceId }, "sync envelope devices")
        assertEquals(emptyList<IncomingEnvelope>(), relay.pending(OWN, 1), "this device's own mailbox")
        val decrypted = decryptOnDevice2(tablet, relay.drain(OWN, 2).single())
        val sync = checkNotNull(decrypted as? Content.SentSync) { "device 2 decrypted $decrypted" }
        assertEquals(OWN, sync.destinationAci, "sentSync destinationAci")
        assertEquals(text, ContentCodec.decodeJson(sync.content), "wrapped text")
    }

    @Test
    fun `typing and receipts to the own aci send nothing`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        relay.calls.clear()

        val typing = sender.send(OWN, Content.Typing(TypingAction.Started, now), now)
        val receipt = sender.send(OWN, Content.Receipt(ReceiptType.Read, listOf(now)), now)

        assertEquals(SendResult.Sent, typing, "typing result")
        assertEquals(SendResult.Sent, receipt, "receipt result")
        assertEquals(emptyList<String>(), relay.calls.filter { it.method == HttpMethod.PUT }.map { it.path }, "PUTs")
    }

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

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val OWN = "00000000-0000-4000-8000-0000000000c1"
    }
}
