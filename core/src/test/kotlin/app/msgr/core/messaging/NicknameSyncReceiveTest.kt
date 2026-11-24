package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.profile.StoredNickname
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import java.util.Base64

/**
 * MSGR-18.4-ANDROID AC5 over the [FakeRelay] two-device harness: a nicknameSync from this account's own linked device
 * (device 2 of the own aci, its first `sync` envelope a PreKeySignalMessage) is applied on device 1; the byte-identical
 * document from another account is ignored; and a document whose timestamp is equal to or older than the stored change
 * is ignored, while a newer one applies.
 */
class NicknameSyncReceiveTest {
    private val now = T
    private val clock = { now }
    private val relay = FakeRelay()
    private val ownIdentity = IdentityKeyPair.generate()
    private val phone = Party(OWN, relay, clock, deviceId = 1, identity = ownIdentity)
    private val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity)
    private val tabletDevices = OwnDevices(DefaultDevicesClient(tablet.http)).also { it.refresh() }
    private val tabletSender =
        MessageSender(tablet.protocol, tablet.http, selfSync = SelfSync(OWN, 2, tabletDevices::deviceIds))

    /** The tablet syncs [document] to its siblings, and the phone processes what arrived. */
    private fun fromTablet(document: Content.NicknameSync): List<ReceiveResult> {
        assertEquals(SendResult.Sent, tabletSender.syncNickname(document), "the tablet's sync")
        return phone.pump()
    }

    @Test
    fun `a nicknameSync from the own aci's linked device is applied`() {
        val results = fromTablet(Content.NicknameSync(T, MARA, "Mars"))

        assertEquals(listOf<ReceiveResult>(ReceiveResult.NicknameUpdated), results, "results")
        assertEquals(StoredNickname("Mars", T), phone.nicknames.nickname(MARA), "the phone's store")
        assertEquals(null, phone.messages.findDirectConversation(MARA), "a conversation was created for the peer")
    }

    @Test
    fun `the same document from any other aci is ignored`() {
        val bob = Party(BOB, relay, clock)
        assertEquals(SendResult.Sent, bob.sender.send(OWN, Content.Text(now, "hi"), now), "Bob's first text")
        phone.pump()
        val document = ContentCodec.encode(Content.NicknameSync(T, MARA, "Mars"))
        val ciphertext = SessionCipher(bob.protocol, SignalProtocolAddress(OWN, 1)).encrypt(document)
        val envelope =
            IncomingEnvelope(
                guid = "bob-nickname",
                type = EnvelopeType.SYNC,
                sourceAci = BOB,
                sourceDeviceId = 1,
                timestamp = now,
                content = Base64.getEncoder().encodeToString(ciphertext.serialize()),
            )
        relay.deliver(OWN, 1, envelope)

        val results = phone.pump()

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), results, "results")
        assertEquals(null, phone.nicknames.nickname(MARA), "the phone's store after Bob's document")
    }

    @Test
    fun `an equal or older timestamp is ignored and a newer one applies`() {
        fromTablet(Content.NicknameSync(T, MARA, "Mars"))

        val equal = fromTablet(Content.NicknameSync(T, MARA, "Red planet"))
        val older = fromTablet(Content.NicknameSync(T - 1, MARA, ""))

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), equal, "equal timestamp")
        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), older, "older timestamp")
        assertEquals(StoredNickname("Mars", T), phone.nicknames.nickname(MARA), "store after equal and older")

        val newer = fromTablet(Content.NicknameSync(T + 1, MARA, ""))

        assertEquals(listOf<ReceiveResult>(ReceiveResult.NicknameUpdated), newer, "newer timestamp")
        assertEquals(StoredNickname("", T + 1), phone.nicknames.nickname(MARA), "store after the newer removal")
    }

    @Test
    fun `a receiver with no nickname store ignores the document without failing`() {
        val receiver =
            MessageReceiver(
                phone.protocol,
                phone.protocol,
                phone.messages,
                phone.sender,
                phone.typing,
                object : MessagingPrefs {},
                OWN,
                clock,
            )
        tabletSender.syncNickname(Content.NicknameSync(T, MARA, "Mars"))

        val results = relay.drain(OWN, 1).map { receiver.process(it) }

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), results, "results")
    }

    private companion object {
        const val T = 1_767_225_600_000L
        const val OWN = "00000000-0000-4000-8000-0000000000c1"
        const val BOB = "00000000-0000-4000-8000-0000000000b2"
        const val MARA = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
    }
}
