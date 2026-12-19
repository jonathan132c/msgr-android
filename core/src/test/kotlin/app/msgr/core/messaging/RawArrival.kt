package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupParty
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import java.util.Base64

/**
 * MSGR-3.22-ANDROID: delivers a producer's exact document BYTES to a phone through the real receive path. The phone is
 * a [GroupParty] (account [OWN], device 1); [tablet] is the same account's device 2; [peer] is another account that
 * shares one group with the phone. The raw helpers encrypt [ContentCodec.pad]ded JSON with real libsignal sessions
 * (established first by an ordinary send), so a document this build cannot read still arrives exactly as it would from
 * a relay: decrypted, then rejected by the codec, never by the transport.
 */
class RawArrival(
    private val clock: () -> Long,
) {
    val relay = FakeRelay()
    val server = FakeGroupServer(relay)
    val phone = GroupParty(OWN, relay, clock)
    val peer = GroupParty(PEER, relay, clock)
    val tablet = GroupParty(OWN, relay, clock, deviceId = 2, identity = phone.party.protocol.identityKeyPair)
    private var guids = 0

    /** A group the phone and [peer] are active members of; the phone owns it. */
    val groupId: String by lazy {
        val created = phone.manager.create("Tenants", "", listOf(PEER))
        assertTrue(created is GroupOutcome.Created, "the group was created: $created")
        peer.pump()
        (created as GroupOutcome.Created).groupId
    }

    private val tabletSender: MessageSender by lazy {
        val devices = OwnDevices(DefaultDevicesClient(tablet.party.http)).also { it.refresh() }
        MessageSender(tablet.party.protocol, tablet.party.http, selfSync = SelfSync(OWN, 2, devices::deviceIds))
    }

    private var tabletSessioned = false
    private var peerSessioned = false

    /** [json] as a `sync` envelope from the own tablet, processed by the phone; returns what the phone answered. */
    fun fromTablet(json: String): List<ReceiveResult> {
        if (!tabletSessioned) {
            val first = tabletSender.syncNickname(Content.NicknameSync(1, PEER, ""))
            assertEquals(SendResult.Sent, first, "the tablet's session with the phone")
            phone.pump()
            tabletSessioned = true
        }
        deliver(tablet, OWN, EnvelopeType.SYNC, json)
        return phone.pump()
    }

    /** [json] as a 1:1 `prekey` envelope from [peer], processed by the phone. */
    fun fromPeer(json: String): List<ReceiveResult> {
        if (!peerSessioned) {
            val first = peer.party.sender.send(OWN, Content.Text(1, "hi"), clock())
            assertEquals(SendResult.Sent, first, "the peer's session with the phone")
            phone.pump()
            peerSessioned = true
        }
        deliver(peer, PEER, EnvelopeType.PREKEY, json)
        return phone.pump()
    }

    /** Garbage that is not a libsignal message, as a 1:1 `ciphertext` envelope from [peer]. */
    fun garbageFromPeer(): List<ReceiveResult> {
        val garbage = Base64.getEncoder().encodeToString(ByteArray(GARBAGE_BYTES) { it.toByte() })
        val envelope = IncomingEnvelope("garbage-${guids++}", EnvelopeType.CIPHERTEXT, PEER, 1, clock(), garbage)
        relay.deliver(OWN, 1, envelope)
        return phone.pump()
    }

    private fun deliver(
        from: GroupParty,
        sourceAci: String,
        type: String,
        json: String,
    ) {
        val cipher = SessionCipher(from.party.protocol, SignalProtocolAddress(OWN, 1))
        val ciphertext = cipher.encrypt(ContentCodec.pad(json.toByteArray()))
        val envelope =
            IncomingEnvelope(
                guid = "raw-${guids++}",
                type = type,
                sourceAci = sourceAci,
                sourceDeviceId = from.party.deviceId,
                timestamp = clock(),
                content = Base64.getEncoder().encodeToString(ciphertext.serialize()),
            )
        relay.deliver(OWN, 1, envelope)
    }

    /** Every stored row of the phone's conversation with [aci] (the Note to Self row for [OWN]), or empty. */
    fun directRows(aci: String): List<MessageRow> {
        val conversation = phone.party.messages.findDirectConversation(aci) ?: return emptyList()
        return phone.party.messages.messages(conversation.id)
    }

    /** Every stored row of [id]'s group conversation. */
    fun groupRows(id: String): List<MessageRow> = phone.party.messages.messages(id)

    companion object {
        const val OWN = "00000000-0000-4000-8000-0000000000c1"
        const val PEER = "00000000-0000-4000-8000-0000000000b2"
        private const val GARBAGE_BYTES = 64
    }
}
