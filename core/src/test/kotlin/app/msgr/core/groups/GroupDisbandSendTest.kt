package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageSender
import app.msgr.core.messaging.MessagingJson
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SelfSync
import app.msgr.core.messaging.SubmitMessagesRequest
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * MSGR-33.3-ANDROID AC3/AC4, the send side of the disband contract over real libsignal stores, [FakeRelay] and
 * [FakeGroupServer]'s DELETE /groups/{id}: admin A (device 1, with linked device 2) disbands its group with B (devices
 * 1 and 2) and C. On a 204: exactly one DELETE, then ONE groupDisband per other roster device — A's own device 2
 * included, the sending device never — each decoding to the vector shape and each confirmed and wiped by that device's
 * production receive path, then A's own wipe, after every document. On a 403, no answer, or a refusal before any
 * request: no document and nothing deleted. On a 404: the existing auto-wipe, no document.
 */
class GroupDisbandSendTest {
    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val a2 = GroupParty(A, relay, clock, deviceId = 2, identity = a.party.protocol.identityKeyPair)
    private val b = GroupParty(B, relay, clock)
    private val b2 = GroupParty(B, relay, clock, deviceId = 2, identity = b.party.protocol.identityKeyPair)
    private val c = GroupParty(C, relay, clock)

    /** What happened, in order: each 1:1 document handed to the sender, and the wipe. */
    private val events = mutableListOf<String>()

    /** Every document A handed to the 1:1 sender, as its canonical JSON. */
    private val documents = mutableListOf<Pair<String, String>>()

    /** A's production 1:1 sender with A's device list (MSGR-7.2), recording what it is handed. */
    private val aOneToOne: ContentSender =
        MessageSender(a.party.protocol, a.party.http, a.party.logger, selfSync = SelfSync(A, 1, { listOf(1, 2) }))
            .let { real ->
                ContentSender { peer, content, timestamp ->
                    events += "send:$peer"
                    documents += peer to ContentCodec.encodeJson(content)
                    real.send(peer, content, timestamp)
                }
            }

    private fun disbander(
        party: GroupParty = a,
        oneToOne: ContentSender = aOneToOne,
    ) = GroupDisband(
        party.groups,
        party.client,
        oneToOne,
        { groupId ->
            events += "wipe"
            party.wiper.wipe(groupId)
        },
        party.aci,
        clock,
        party.party.logger,
    )

    /**
     * A's group with B and C, held by every device, one message of A's on record; every 1:1 session with A answered
     * once from the far side, so A's next 1:1 document to each is an ordinary `ciphertext` envelope.
     */
    private fun heldGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B, C)) as GroupOutcome.Created
        val groupId = created.groupId
        listOf(b, b2, c).forEach { it.pump() }
        a2.groups.putGroup(checkNotNull(a.groups.group(groupId)))
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "hello"), "A's group message")
        listOf(b, b2, c).forEach { it.party.sender.send(A, Content.Text(now, "hi"), now) }
        MessageSender(a2.party.protocol, a2.party.http, selfSync = SelfSync(A, 2, { listOf(1, 2) }))
            .send(A, Content.Text(now, "note"), now)
        a.pump()
        listOf(B to 1, B to 2, C to 1, A to 2).forEach { (aci, device) -> relay.drain(aci, device) }
        listOf(b, b2, c, a2).forEach { assertNotNull(it.groups.group(groupId), "${it.aci} holds the group") }
        return groupId
    }

    private fun callsFromA(since: Int): List<FakeRelay.Call> = relay.calls.drop(since).filter { it.callerAci == A }

    private fun messagePuts(calls: List<FakeRelay.Call>) = calls.filter {
        it.method == HttpMethod.PUT && it.path.startsWith("/messages/")
    }

    private fun assertHeldByA(
        groupId: String,
        why: String,
    ) {
        assertNotNull(a.groups.group(groupId), "$why: A's group record (key, roster)")
        assertNotNull(a.party.messages.conversation(groupId), "$why: A's group conversation")
        assertEquals(1, a.party.messages.messages(groupId).size, "$why: A's group rows")
    }

    private fun assertWipedOnA(
        groupId: String,
        why: String,
    ) {
        assertNull(a.groups.group(groupId), "$why: A's group record (key, roster)")
        assertNull(a.party.messages.conversation(groupId), "$why: A's group conversation")
        assertEquals(emptyList<Any>(), a.party.messages.messages(groupId), "$why: A's group rows")
    }

    @Test
    fun `a 204 sends one vector-shaped groupDisband to every other roster device, then wipes the group`() {
        val groupId = heldGroup()
        val since = relay.calls.size

        val outcome = disbander().disband(groupId)

        assertEquals(GroupOutcome.Done, outcome, "the disband")
        val calls = callsFromA(since)
        val deletes = calls.filter { it.method == HttpMethod.DELETE }
        assertEquals(listOf("/groups/$groupId"), deletes.map { it.path }, "DELETE requests")
        val puts = messagePuts(calls)
        assertTrue(calls.indexOf(deletes.single()) < calls.indexOf(puts.first()), "the DELETE comes first: $calls")
        val items =
            puts.flatMap { put ->
                val body = MessagingJson.decodeFromString<SubmitMessagesRequest>(checkNotNull(put.request.jsonBody))
                body.messages.map { Triple(put.path.removePrefix("/messages/"), it.destinationDeviceId, it.type) }
            }
        val addressed = items.map { (aci, device, _) -> aci to device }
        assertEquals(setOf(B to 1, B to 2, C to 1, A to 2), addressed.toSet(), "the devices addressed")
        assertEquals(addressed.size, addressed.toSet().size, "one document per device: $addressed")
        assertTrue(items.all { it.third == "ciphertext" }, "envelope types: $items")
        val expected = """{"groupId":"$groupId","kind":"groupDisband","timestamp":$T0,"v":1}"""
        assertEquals(setOf(A, B, C), documents.map { it.first }.toSet(), "the roster's accounts")
        assertTrue(documents.all { it.second == expected }, "the documents: $documents")
        assertEquals("wipe", events.last(), "the wipe comes after every document: $events")
        assertEquals(1, events.count { it == "wipe" }, "wipes: $events")
        assertWipedOnA(groupId, "after a 204")
        listOf(b, b2, c, a2).forEach { device ->
            assertEquals(listOf(ReceiveResult.GroupWiped), device.pump(), "${device.aci}.${device.party.deviceId}")
            assertNull(device.groups.group(groupId), "${device.aci}.${device.party.deviceId} still holds the group")
        }
        assertTrue(a.party.logger.lines.none { groupId in it }, "a log line carried the group id")
    }

    @Test
    fun `a failed 1 to 1 leg after the 204 still wipes the group`() {
        val groupId = heldGroup()
        relay.scriptPutMessages({ FakeRelay.offline() }, { FakeRelay.offline() })

        val outcome = disbander().disband(groupId)

        assertEquals(GroupOutcome.Done, outcome, "the disband")
        assertWipedOnA(groupId, "after a lost leg")
        assertTrue(a.party.logger.lines.any { it.endsWith("group_disband_undelivered") }, "${a.party.logger.lines}")
    }

    @Test
    fun `a 403 sends no groupDisband and deletes nothing`() {
        val groupId = heldGroup()
        // The relay demoted A meanwhile: A's own view still says admin, so the DELETE goes out and is refused.
        server.groups.getValue(groupId).members[A] = GroupRole.Member
        val since = relay.calls.size

        val outcome = disbander().disband(groupId)

        assertEquals(GroupFailure.NotAllowed, outcome, "the disband")
        val calls = callsFromA(since)
        assertEquals(1, calls.count { it.method == HttpMethod.DELETE }, "DELETE requests: $calls")
        assertEquals(emptyList<Any>(), messagePuts(calls), "documents sent")
        assertTrue(documents.isEmpty() && "wipe" !in events, "events: $events")
        assertHeldByA(groupId, "after a 403")
        assertNotNull(server.groups[groupId], "the relay's group")
    }

    @Test
    fun `no answer to the DELETE sends no groupDisband and deletes nothing`() {
        val groupId = heldGroup()
        val routes = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.DELETE) throw IOException("offline")
            routes?.invoke(caller, device, request)
        }
        val since = relay.calls.size

        val outcome = disbander().disband(groupId)

        assertEquals(GroupFailure.NetworkUnavailable, outcome, "the disband")
        assertEquals(emptyList<Any>(), messagePuts(callsFromA(since)), "documents sent")
        assertTrue(documents.isEmpty() && "wipe" !in events, "events: $events")
        assertHeldByA(groupId, "after no answer")
    }

    @Test
    fun `a member is refused before any request`() {
        val groupId = heldGroup()
        val since = relay.calls.size

        val outcome = disbander(c, ContentSender { _, _, _ -> error("a member sent a document") }).disband(groupId)

        assertEquals(GroupFailure.NotAllowed, outcome, "a member's disband")
        assertEquals(emptyList<Any>(), relay.calls.drop(since), "requests")
        assertNotNull(c.groups.group(groupId), "C's group")
        assertNotNull(server.groups[groupId], "the relay's group")
    }

    @Test
    fun `a 404 is the existing auto-wipe with no groupDisband`() {
        val groupId = heldGroup()
        server.disband(groupId)
        val since = relay.calls.size

        val outcome = disbander().disband(groupId)

        assertEquals(GroupFailure.NotFound, outcome, "the disband of a group the relay no longer has")
        assertEquals(emptyList<Any>(), messagePuts(callsFromA(since)), "documents sent")
        assertTrue(documents.isEmpty(), "documents: $documents")
        assertTrue("wipe" !in events, "the disband wiped a second time: $events")
        assertWipedOnA(groupId, "after a 404 (GroupClient's onGroupGone)")
    }

    private companion object {
        const val T0 = 1_800_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val NAME = "Tenants Union"
    }
}
