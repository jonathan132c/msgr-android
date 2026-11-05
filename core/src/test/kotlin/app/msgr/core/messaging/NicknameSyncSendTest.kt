package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.profile.InMemoryNicknameStore
import app.msgr.core.profile.Nicknames
import app.msgr.core.profile.StoredNickname
import app.msgr.core.registration.HttpMethod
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
 * MSGR-18.4-ANDROID AC4 over the recording [FakeRelay]: with one linked device (GET /devices lists 1 and 2), saving a
 * nickname for Mara stores it and sends exactly ONE batch, PUT /messages/{ownAci}, whose one envelope is tagged `sync`
 * and decrypts on device 2 to the top-level nicknameSync document (never a sentSync) — and not one request names
 * Mara's aci, nor does any request body carry the nickname in plaintext.
 */
class NicknameSyncSendTest {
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
    private val store = InMemoryNicknameStore()
    private val nicknames = Nicknames(store, { sender.syncNickname(it) }, clock, logger)

    private fun requests(): List<String> = relay.calls.map { "${it.method} ${it.path}" }

    private fun decryptOnDevice2(
        tablet: Party,
        envelope: IncomingEnvelope,
    ): Content {
        val cipher = SessionCipher(tablet.protocol, SignalProtocolAddress(OWN, 1))
        val bytes = Base64.getDecoder().decode(envelope.content)
        val padded =
            if (envelope.type == EnvelopeType.SYNC && runCatching { PreKeySignalMessage(bytes) }.isSuccess) {
                cipher.decrypt(PreKeySignalMessage(bytes))
            } else {
                cipher.decrypt(SignalMessage(bytes))
            }
        return ContentCodec.decode(padded)
    }

    @Test
    fun `saving a nickname sends exactly one sync envelope to the own aci and none to the peer`() {
        val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        relay.calls.clear()

        val saved = nicknames.save(MARA, "Mars")

        assertTrue(saved, "save refused")
        assertEquals(StoredNickname("Mars", T0), store.nickname(MARA), "stored")
        val batches = relay.putsFrom(OWN, OWN)
        assertEquals(1, batches.size, "batches to the own aci: ${requests()}")
        val envelopes = batches.single().messages
        assertEquals(1, envelopes.size, "envelopes in the batch: ${envelopes.map { it.destinationDeviceId }}")
        assertEquals(2, envelopes.single().destinationDeviceId, "addressed device")
        assertEquals(EnvelopeType.SYNC, envelopes.single().type, "envelope type")
        assertEquals(
            emptyList<String>(),
            relay.calls.filter { MARA in it.path }.map { "${it.method} ${it.path}" },
            "requests naming the peer",
        )
        assertEquals(emptyList<SubmitMessagesRequest>(), relay.putsFrom(OWN, MARA), "batches to the peer")
        // Quoted forms only: base64 ciphertext has no quote or backslash, so it can never match by chance.
        val bodies = relay.calls.mapNotNull { it.request.jsonBody }
        val plaintext = listOf("nicknameSync", "\"Mars\"", "Mars\\\"")
        assertTrue(bodies.none { body -> plaintext.any { it in body } }, "a request body carries plaintext")

        val decrypted = decryptOnDevice2(tablet, relay.drain(OWN, 2).single())

        assertEquals(Content.NicknameSync(T0, MARA, "Mars"), decrypted, "device 2 decrypted $decrypted")
    }

    @Test
    fun `removing it sends one more sync envelope carrying the empty nickname`() {
        val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        nicknames.save(MARA, "Mars")
        relay.drain(OWN, 2).single().let { decryptOnDevice2(tablet, it) }
        now += 60_000
        relay.calls.clear()

        assertTrue(nicknames.remove(MARA), "remove refused")

        assertEquals(1, relay.putsFrom(OWN, OWN).size, "batches: ${requests()}")
        assertEquals(EnvelopeType.SYNC, relay.putsFrom(OWN, OWN).single().messages.single().type, "envelope type")
        val decrypted = decryptOnDevice2(tablet, relay.drain(OWN, 2).single())
        assertEquals(Content.NicknameSync(now, MARA, ""), decrypted, "device 2 decrypted $decrypted")
        assertTrue(relay.calls.none { MARA in it.path }, "a request named the peer: ${requests()}")
    }

    @Test
    fun `with no linked device the save is local and nothing is sent`() {
        relay.calls.clear()

        assertTrue(nicknames.save(MARA, "Mars"), "save refused")

        assertEquals(StoredNickname("Mars", T0), store.nickname(MARA), "stored")
        assertEquals(listOf("GET /devices"), requests().filter { it.contains("devices") }, "device list reads")
        assertEquals(emptyList<String>(), requests().filter { it.startsWith("PUT") }, "PUTs")
    }

    @Test
    fun `a nicknameSync handed to send for the peer still goes only to the own devices`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        relay.calls.clear()

        val result = sender.send(MARA, Content.NicknameSync(T0, MARA, "Mars"), T0)

        assertEquals(SendResult.Sent, result, "send result")
        val puts = relay.calls.filter { it.method == HttpMethod.PUT }.map { it.path }
        assertEquals(listOf("/messages/$OWN"), puts, "PUTs")
    }

    @Test
    fun `an unchanged or blank nickname stores and sends nothing`() {
        Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
        ownDevices.refresh()
        nicknames.save(MARA, "Mars")
        relay.calls.clear()

        val unchanged = nicknames.save(MARA, "  Mars ")
        val blank = nicknames.save(MARA, "   ")

        assertEquals(false, unchanged, "unchanged saved")
        assertEquals(false, blank, "blank saved")
        assertEquals(emptyList<String>(), requests().filter { it.startsWith("PUT") }, "PUTs")
    }

    private companion object {
        const val T0 = 1_767_225_600_000L
        const val OWN = "00000000-0000-4000-8000-0000000000c1"
        const val MARA = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
    }
}
