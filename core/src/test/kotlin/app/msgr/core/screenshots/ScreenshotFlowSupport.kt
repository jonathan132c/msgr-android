package app.msgr.core.screenshots

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.messaging.Decrypted
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageSender
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.SelfSync
import app.msgr.core.messaging.decryptEnvelope
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress

/** Shared fixtures of the screenshot-privacy two-party tests (MSGR-33.9-ANDROID). */
internal object ScreenshotFlow {
    const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
    const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    const val T = 1_800_000_000_000L

    /** The unpadded JSON [recipient] decrypts [envelope] to. Its ratchet step is consumed: never process it too. */
    fun jsonOf(
        recipient: Party,
        envelope: IncomingEnvelope,
    ): String {
        val address = SignalProtocolAddress(checkNotNull(envelope.sourceAci), envelope.sourceDeviceId ?: 1)
        val bytes = (decryptEnvelope(recipient.protocol, recipient.aci, address, envelope) as Decrypted.Bytes).bytes
        return String(ContentCodec.unpad(bytes), Charsets.UTF_8)
    }

    /** The screenshot-policy system rows [party] holds in [conversationId], oldest first. */
    fun policyRows(
        party: Party,
        conversationId: String,
    ): List<MessageRow> = party.messages.messages(conversationId).filter { it.kind == MessageKind.ScreenshotPolicy }
}

/**
 * Person A (device 1, plus a linked device 2 that is told through sentSync) and person B (one device, who knows A as
 * [peerTitle]) over one [FakeRelay], with A's outbox sending through a [MessageSender] that has [SelfSync]. Every
 * person's chat with the other exists already; [now] is the one pinned clock.
 */
internal class ScreenshotPair(
    peerTitle: String = "Mara",
) {
    var now = ScreenshotFlow.T
    private val clock = { now }
    val relay = FakeRelay()
    private val aIdentity = IdentityKeyPair.generate()
    val a1 = Party(ScreenshotFlow.A, relay, clock, deviceId = 1, identity = aIdentity)
    val a2 = Party(ScreenshotFlow.A, relay, clock, deviceId = 2, identity = aIdentity)
    val b = Party(ScreenshotFlow.B, relay, clock)
    private val ownDevices = OwnDevices(DefaultDevicesClient(a1.http)).also { it.refresh() }
    private val aSender =
        MessageSender(
            a1.protocol,
            a1.http,
            a1.logger,
            selfSync = SelfSync(ScreenshotFlow.A, 1, ownDevices::deviceIds, ownDevices::generation),
        )

    /** A's outbox: the toggle's one queued row goes through [aSender], so the other own device is told. */
    val outbox = Outbox(a1.messages, aSender, ScreenshotFlow.A, clock, a1.screenshots)
    val aChat = a1.messages.directConversation(ScreenshotFlow.B, now)
    val a2Chat = a2.messages.directConversation(ScreenshotFlow.B, now)
    val bChat =
        b.messages.directConversation(ScreenshotFlow.A, now).also {
            b.messages.putConversation(it.copy(title = peerTitle))
        }

    /** Advances the clock one second and runs A's outbox. */
    fun runOutbox() {
        now += 1_000
        outbox.runDue(now)
    }

    /** A sends B the document [content] at [timestamp], bypassing the outbox (an old or repeated document). */
    fun sendFromA(
        content: Content,
        timestamp: Long,
    ) = a1.sender.send(ScreenshotFlow.B, content, timestamp)
}
