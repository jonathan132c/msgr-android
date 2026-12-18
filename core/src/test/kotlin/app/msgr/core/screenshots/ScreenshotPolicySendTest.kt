package app.msgr.core.screenshots

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageSender
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.SelfSync
import app.msgr.core.screenshots.ScreenshotFlow.A
import app.msgr.core.screenshots.ScreenshotFlow.B
import app.msgr.core.screenshots.ScreenshotFlow.T
import app.msgr.core.screenshots.ScreenshotFlow.jsonOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair

/**
 * MSGR-33.9-ANDROID AC1 over [FakeRelay]: A (devices 1 and a linked 2) turns the 1:1 switch on for Mara (B, devices 1
 * and 2). Exactly ONE screenshotPolicy batch reaches every B device — each decrypting to the vector's bytes — and
 * exactly ONE sentSync batch reaches A's device 2 only; texts sent while the requirement is on carry
 * `"blockScreenshotters":true`, and one sent before, or after the switch went off, does not.
 */
class ScreenshotPolicySendTest {
    private var now = T
    private val clock = { now }
    private val relay = FakeRelay()
    private val aIdentity = IdentityKeyPair.generate()
    private val bIdentity = IdentityKeyPair.generate()
    private val a1 = Party(A, relay, clock, deviceId = 1, identity = aIdentity)
    private val a2 = Party(A, relay, clock, deviceId = 2, identity = aIdentity)
    private val b1 = Party(B, relay, clock, deviceId = 1, identity = bIdentity)
    private val b2 = Party(B, relay, clock, deviceId = 2, identity = bIdentity)
    private val ownDevices = OwnDevices(DefaultDevicesClient(a1.http))
    private val selfSync = SelfSync(A, 1, ownDevices::deviceIds, ownDevices::generation)
    private val sender = MessageSender(a1.protocol, a1.http, a1.logger, selfSync = selfSync)
    private val outbox = Outbox(a1.messages, sender, A, clock, a1.screenshots)
    private val conversation = a1.messages.directConversation(B, now)

    private fun policyJson(
        required: Boolean,
        at: Long,
    ) = """{"blockScreenshotters":$required,"kind":"screenshotPolicy","timestamp":$at,"v":1}"""

    private fun runOutbox() {
        now += 1_000
        outbox.runDue(now)
    }

    @Test
    fun `turning the switch on sends one policy to every peer device and one sentSync to the other own device`() {
        ownDevices.refresh()
        relay.calls.clear()
        val row = checkNotNull(outbox.changeScreenshotPolicy(conversation.id, B, required = true)) { "no row queued" }

        runOutbox()

        val toPeer = relay.putsFrom(A, B)
        assertEquals(1, toPeer.size, "PUT /messages/$B batches: ${relay.calls}")
        assertEquals(listOf(1, 2), toPeer.single().messages.map { it.destinationDeviceId }.sorted(), "peer devices")
        val expected = policyJson(required = true, at = row.sentAt)
        listOf(b1, b2).forEach { device ->
            val envelope = relay.drain(B, device.deviceId).single()
            assertEquals(expected, jsonOf(device, envelope), "document B${device.deviceId} decrypted")
        }
        val toOwn = relay.putsFrom(A, A)
        assertEquals(1, toOwn.size, "PUT /messages/$A batches: ${relay.calls}")
        assertEquals(listOf(2), toOwn.single().messages.map { it.destinationDeviceId }, "own devices addressed")
        val sync = ContentCodec.decodeJson(jsonOf(a2, relay.drain(A, 2).single()))
        assertTrue(sync is Content.SentSync, "device 2 decrypted $sync")
        assertEquals(B, (sync as Content.SentSync).destinationAci, "sentSync destination")
        assertEquals(expected, sync.content, "the wrapped document")
        assertEquals(emptyList<Any>(), relay.pending(A, 1), "device 1 got its own copy")
    }

    @Test
    fun `a text carries the field while the requirement is on, and one sent before it or after it went off does not`() {
        val before = outbox.enqueue(conversation.id, "before")
        runOutbox()
        outbox.changeScreenshotPolicy(conversation.id, B, required = true)
        runOutbox()
        val during = outbox.enqueue(conversation.id, "during")
        runOutbox()
        outbox.changeScreenshotPolicy(conversation.id, B, required = false)
        runOutbox()
        val after = outbox.enqueue(conversation.id, "after")
        runOutbox()

        val documents = relay.drain(B, 1).map { jsonOf(b1, it) }
        assertEquals(5, documents.size, "documents B1 got: $documents")
        assertFalse("blockScreenshotters" in documents[0], "text '${before.body}' before the switch: ${documents[0]}")
        val policy = ContentCodec.decodeJson(documents[1])
        assertTrue(policy is Content.ScreenshotPolicy && policy.blockScreenshotters, "second document ${documents[1]}")
        assertTrue(""""blockScreenshotters":true}""" in documents[2], "text '${during.body}' while on: ${documents[2]}")
        assertTrue(""""blockScreenshotters":false""" in documents[3], "the off policy: ${documents[3]}")
        assertFalse("blockScreenshotters" in documents[4], "text '${after.body}' after off: ${documents[4]}")
    }

    @Test
    fun `a text queued while the requirement was on does not re-assert it once it went off before the attempt`() {
        outbox.changeScreenshotPolicy(conversation.id, B, required = true)
        runOutbox()
        outbox.enqueue(conversation.id, "late")
        outbox.changeScreenshotPolicy(conversation.id, B, required = false)
        runOutbox()

        val documents = relay.drain(B, 1).map { jsonOf(b1, it) }
        val text = documents.single { """"kind":"text"""" in it }
        assertFalse("blockScreenshotters" in text, "the queued text re-asserted the requirement: $text")
    }

    @Test
    fun `a failed first attempt is retried on the schedule and the policy reaches the peer exactly once`() {
        val row = checkNotNull(outbox.changeScreenshotPolicy(conversation.id, B, required = true)) { "no row queued" }
        relay.scriptPutMessages({ FakeRelay.offline() })

        runOutbox()
        assertEquals(MessageStatus.Sending, a1.messages.message(row.id)?.status, "after the failed attempt")
        assertEquals(emptyList<Any>(), relay.pending(B, 1), "a failed attempt delivered something")
        now += 2_000
        outbox.runDue(now)

        assertEquals(MessageStatus.Sent, a1.messages.message(row.id)?.status, "after the retry")
        assertEquals(1, relay.pending(B, 1).size, "policies B1 holds")
        now += 60_000
        outbox.runDue(now)
        assertEquals(1, relay.pending(B, 1).size, "a finished toggle was sent again")
    }

    @Test
    fun `turning on a requirement that is already on queues and sends nothing`() {
        outbox.changeScreenshotPolicy(conversation.id, B, required = true)
        runOutbox()
        relay.calls.clear()

        val again = outbox.changeScreenshotPolicy(conversation.id, B, required = true)
        runOutbox()

        assertEquals(null, again, "a no-op toggle queued a row")
        assertEquals(emptyList<Any>(), relay.putsFrom(A, B), "requests: ${relay.calls}")
    }

    @Test
    fun `a newer decision outranks an older one even when the clock has not moved`() {
        val on = checkNotNull(outbox.changeScreenshotPolicy(conversation.id, B, required = true)) { "on" }
        val off = checkNotNull(outbox.changeScreenshotPolicy(conversation.id, B, required = false)) { "off" }

        assertTrue(off.sentAt > on.sentAt, "off at ${off.sentAt} is not after on at ${on.sentAt}")
        assertFalse(a1.screenshots.mine(B), "the stored requirement after on then off")
    }
}
