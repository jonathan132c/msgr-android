package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.messaging.DecryptFailure
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.EnvelopeProcessor
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageSender
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SelfSync
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.17-ANDROID (Jira MSGR-635): a group send addresses the sender's OWN linked devices. Before the fix
 * GroupSender.attempt dropped every device of the own aci, so the relay — which expects every registered device of
 * every active member but the sending one — answered 409 on every send from an account with a linked device. A, B and
 * C on real libsignal stores over [FakeRelay] + [FakeGroupServer]; A's linked device 2 shares A's identity key.
 */
class GroupOwnDevicesTest {
    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)

    private fun createGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B, C))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        val groupId = (created as GroupOutcome.Created).groupId
        b.pump()
        c.pump()
        return groupId
    }

    private fun linkOwnDevice(): GroupParty {
        val identity = a.party.protocol.identityKeyPair
        return GroupParty(A, relay, clock, deviceId = 2, identity = identity)
    }

    private fun GroupMessagesRequest.devices(): Set<Pair<String, Int>> = messages
        .map { it.destinationAci to it.destinationDeviceId }
        .toSet()

    @Test
    fun `the first group batch addresses an own linked device that holds a session and never the sending device`() {
        val groupId = createGroup()
        linkOwnDevice()
        // The session with device 2 comes from MSGR-7.2's own-device path: a Note to Self synced to the sibling.
        val selfSync = SelfSync(A, 1, { listOf(1, 2) })
        MessageSender(a.party.protocol, a.party.http, selfSync = selfSync).send(A, Content.Text(now, "note"), now)
        val before = server.batches(groupId).size

        val sent = a.manager.send(groupId, "hello")

        val first = server.batches(groupId).drop(before).first().devices()
        assertTrue(A to 2 in first, "the first batch did not address own device 2: $first")
        assertTrue(A to 1 !in first, "the first batch addressed the sending device: $first")
        assertEquals(setOf(A to 2, B to 1, C to 1), first, "the first batch's devices")
        assertEquals(GroupOutcome.Done, sent, "A's send")
        assertEquals(1, server.batches(groupId).size - before, "group batches for one send")
    }

    @Test
    fun `a 409 naming own device 2 is repaired by one retry that addresses it, with no 1 to 1 distribution to A`() {
        val groupId = createGroup()
        val a2 = linkOwnDevice()
        val before = server.batches(groupId).size
        val callsBefore = relay.calls.size

        val sent = a.manager.send(groupId, "hello")

        val batches = server.batches(groupId).drop(before).map { it.devices() }
        assertEquals(2, batches.size, "group batches for one send: $batches")
        assertTrue(A to 2 !in batches[0], "the first batch already addressed device 2: ${batches[0]}")
        assertEquals(setOf(A to 2, B to 1, C to 1), batches[1], "the retried batch")
        assertEquals(GroupOutcome.Done, sent, "A's send")
        val during = relay.calls.drop(callsBefore).filter { it.callerAci == A && it.callerDevice == 1 }
        val toOwn = during.filter { it.method == HttpMethod.PUT && it.path == "/messages/$A" }
        assertTrue(toOwn.isEmpty(), "a 1:1 batch went to the own aci: $toOwn")
        val fetched = during.filter { it.method == HttpMethod.GET && it.path.startsWith("/keys/$A/") }.map { it.path }
        assertEquals(listOf("/keys/$A/2"), fetched, "own key fetches")
        assertEquals(setOf(B, C), a.groups.group(groupId)?.senderKeySentTo, "who holds A's sender key")
        val delivered = relay.pending(A, 2)
        assertEquals(1, delivered.size, "device 2's mailbox: $delivered")
        assertEquals(groupId, delivered.single().groupId, "device 2's envelope group")
        assertTrue(a2.party.messages.messages(groupId).isEmpty(), "device 2 stored a row before processing")
    }

    @Test
    fun `an own-aci group item a linked device cannot decrypt is acked as quarantined with no message row`() {
        val groupId = createGroup()
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "hello"), "A's send")
        val ciphertext = server.batches(groupId).last().messages.first().content
        val a2 = linkOwnDevice()
        // The linked device knows the group (as a synced device would) but never got A's sender key.
        a2.groups.putGroup(checkNotNull(a.groups.group(groupId)))
        val envelope = IncomingEnvelope(GUID, "ciphertext", A, 1, now, ciphertext, groupId)
        val processor = EnvelopeProcessor(a2.receiver, a2.party.messages, clock)

        val outcome = processor.process(envelope)

        val expected = EnvelopeOutcome.Ack(ReceiveResult.DecryptFailed(DecryptFailure.NoSession))
        assertEquals(expected, outcome, "device 2's handling of A's own group item")
        assertTrue(a2.party.messages.isQuarantined(GUID), "the item was not recorded quarantined")
        val rows = a2.party.messages.messages(groupId)
        assertEquals(0, rows.size, "device 2 stored rows for an undecryptable item: $rows")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val NAME = "Tenants Union"
        const val GUID = "6e17aaaa-0000-4000-8000-000000000001"
    }
}
