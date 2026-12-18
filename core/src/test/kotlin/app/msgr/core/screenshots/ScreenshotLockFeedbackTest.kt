package app.msgr.core.screenshots

import app.msgr.core.content.Content
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageSender
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.SelfSync
import app.msgr.core.registration.HttpResponse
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
 * MSGR-33.9-ANDROID AC8 over [FakeRelay]: THIS phone is B (device 1, plus a linked device 2 that must hear nothing);
 * the peer is A, who has two devices. B's Block screenshots setting is a mutable supplier. A direct chat that becomes
 * locked sends exactly one screenshotLock to A's devices, an unlock one more, and a re-evaluation with no change none.
 */
class ScreenshotLockFeedbackTest {
    private var now = T
    private val clock = { now }
    private val relay = FakeRelay()
    private val bIdentity = IdentityKeyPair.generate()
    private val phone = Party(B, relay, clock, deviceId = 1, identity = bIdentity)
    private val tablet = Party(B, relay, clock, deviceId = 2, identity = bIdentity)
    private val aIdentity = IdentityKeyPair.generate()
    private val a1 = Party(A, relay, clock, deviceId = 1, identity = aIdentity)
    private val a2 = Party(A, relay, clock, deviceId = 2, identity = aIdentity)
    private val ownDevices = OwnDevices(DefaultDevicesClient(phone.http)).also { it.refresh() }
    private val selfSync = SelfSync(B, 1, ownDevices::deviceIds, ownDevices::generation)
    private val sender = MessageSender(phone.protocol, phone.http, phone.logger, selfSync = selfSync)
    private var setting: Boolean? = false
    private val feedback = ScreenshotLockFeedback(phone.messages, phone.screenshots, sender, clock, { setting })
    private val chat = phone.messages.directConversation(A, now)

    private fun lockJson(
        locked: Boolean,
        at: Long,
    ) = """{"kind":"screenshotLock","locked":$locked,"timestamp":$at,"v":1}"""

    private fun requests(to: String) = relay.putsFrom(B, to)

    /** The peer requires blocking of this phone from now on (its policy arrived and was applied). */
    private fun peerRequires(required: Boolean) {
        now += 1_000
        phone.screenshots.applyRequirement(A, RequirementDirection.Theirs, required, now)
    }

    @Test
    fun `a chat that becomes locked sends exactly one lock to the peer's devices and none to own devices`() {
        peerRequires(true)
        relay.calls.clear()

        val sent = feedback.evaluate(A)

        assertTrue(sent, "nothing was sent; log ${phone.logger.lines}; calls ${relay.calls}")
        assertEquals(1, requests(A).size, "PUT /messages/$A: ${relay.calls}")
        assertEquals(0, requests(B).size, "PUT /messages/$B (own devices): ${relay.calls}")
        assertEquals(listOf(1, 2), requests(A).single().messages.map { it.destinationDeviceId }.sorted(), "devices")
        listOf(a1, a2).forEach { device ->
            val envelope = relay.drain(A, device.deviceId).single()
            assertEquals(lockJson(true, now), jsonOf(device, envelope), "document A${device.deviceId} decrypted")
        }
        assertEquals(emptyList<Any>(), relay.pending(B, tablet.deviceId), "the linked device heard about the lock")
        assertEquals(true, phone.screenshots.lastSentLock(A), "the sent state was not recorded")
    }

    @Test
    fun `when the chat unlocks one more lock with false goes out, and a re-evaluation with no change sends none`() {
        peerRequires(true)
        val lockedAt = now
        feedback.evaluate(A)
        relay.calls.clear()

        setting = true
        now += 1_000
        assertTrue(feedback.evaluate(A), "the unlock sent nothing")
        assertEquals(1, requests(A).size, "PUT /messages/$A after the unlock: ${relay.calls}")
        val documents = relay.drain(A, 1).map { jsonOf(a1, it) }
        assertEquals(listOf(lockJson(true, lockedAt), lockJson(false, now)), documents, "A1's documents")

        relay.calls.clear()
        assertFalse(feedback.evaluate(A), "an unchanged state was sent (first re-evaluation)")
        assertFalse(feedback.evaluate(A), "an unchanged state was sent (second re-evaluation)")
        val messageRequests = relay.calls.filter { it.path.startsWith("/messages") }
        assertEquals(emptyList<Any>(), messageRequests, "requests after two unchanged evaluations")
    }

    @Test
    fun `the first evaluation after install sends the state even when the chat is not locked`() {
        setting = true
        peerRequires(false)

        assertTrue(feedback.evaluate(A), "no first-evaluation document")

        assertEquals(1, requests(A).size, "PUT /messages/$A: ${relay.calls}")
        assertEquals(false, phone.screenshots.lastSentLock(A), "the sent state")
    }

    @Test
    fun `a failed send records nothing and the next evaluation sends again`() {
        peerRequires(true)
        relay.scriptPutMessages({ HttpResponse(500, "{}") })

        assertFalse(feedback.evaluate(A), "a failed send reported sent")
        assertEquals(null, phone.screenshots.lastSentLock(A), "a failed send was recorded as sent")
        assertTrue(feedback.evaluate(A), "the next evaluation did not re-send")
        assertEquals(true, phone.screenshots.lastSentLock(A), "the re-send was not recorded")
    }

    @Test
    fun `nothing is sent while the setting is unread, for a request or for a blocked chat`() {
        peerRequires(true)
        setting = null
        assertFalse(feedback.evaluate(A), "sent while the setting was unread")

        setting = false
        phone.messages.putConversation(chat.copy(request = true))
        assertFalse(feedback.evaluate(A), "sent to a message request")
        phone.messages.putConversation(chat.copy(request = false, blocked = true))
        assertFalse(feedback.evaluate(A), "sent to a blocked chat")
        assertEquals(emptyList<Any>(), requests(A), "requests: ${relay.calls}")
    }

    @Test
    fun `a received policy that changes the peer's requirement triggers the evaluation`() {
        val peer = a1
        phone.onTheirsChanged = phone.lockFeedback::evaluate
        phone.blockScreenshots = false
        peer.sender.send(B, Content.ScreenshotPolicy(now + 500, true), now + 500)

        phone.pump()

        // The first PUT names only device 1 and is answered 409; the repaired one reaches both of A's devices.
        assertEquals(listOf(1, 1), listOf(1, 2).map { relay.pending(A, it).size }, "locks A's devices hold")
        assertEquals(true, phone.screenshots.lastSentLock(A), "the trigger sent no lock")
    }
}
