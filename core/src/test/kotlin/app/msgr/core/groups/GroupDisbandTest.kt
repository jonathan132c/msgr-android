package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.content.Content
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.EnvelopeProcessor
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import java.io.IOException
import java.util.Base64
import java.util.UUID

/**
 * MSGR-33.13-ANDROID: a disbanded group is wiped from this device on a CONFIRMED groupDisband or on any group-route
 * 404, and nothing else. Each groupDisband is a real 1:1 envelope from the admin, decrypted and dispatched by the
 * production receive path ([EnvelopeProcessor] → MessageReceiver → GroupReceiver); GET /groups/{id} answers over
 * FakeGroupServer, scripted per case. "Wiped" is the store's own view: no group record, no group conversation, no
 * message row.
 */
class GroupDisbandTest {
    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)

    /** The relay's own group routes, restored once a scripted outage is over. */
    private val serverRoutes = relay.extraRoutes
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val processor = EnvelopeProcessor(b.receiver, b.party.messages, clock)

    /** A's group with B, one message from A stored on B; returns the group id. */
    private fun heldGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B)) as GroupOutcome.Created
        assertEquals(listOf(ReceiveResult.GroupUpdated, ReceiveResult.GroupUpdated), b.pump(), "B's keys")
        assertEquals(GroupOutcome.Done, a.manager.send(created.groupId, "hello"), "A's group message")
        assertTrue(b.pump().single() is ReceiveResult.Stored, "B stores A's group message")
        assertEquals(1, b.party.messages.messages(created.groupId).size, "B's group rows before")
        return created.groupId
    }

    /** A sends the groupDisband 1:1; B's production pipeline processes it. Returns each envelope's outcome. */
    private fun disbandReachesB(groupId: String): List<EnvelopeOutcome> {
        assertEquals(SendResult.Sent, a.party.sender.send(B, Content.GroupDisband(groupId, now), now), "A's send")
        return relay.drain(B, 1).map(processor::process)
    }

    /** GET /groups/{[groupId]} answers [answer] (a throw is no answer at all); every other route is the relay's. */
    private fun scriptGet(
        groupId: String,
        answer: () -> HttpResponse,
    ) {
        val routes = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.GET && request.path == "/groups/$groupId") {
                answer()
            } else {
                routes?.invoke(caller, device, request)
            }
        }
    }

    private fun assertHeld(
        groupId: String,
        rows: Int,
        why: String,
    ) {
        assertNotNull(b.groups.group(groupId), "$why: B's group record")
        assertNotNull(b.party.messages.conversation(groupId), "$why: B's group conversation")
        assertEquals(rows, b.party.messages.messages(groupId).size, "$why: B's group rows")
    }

    private fun assertWiped(
        party: GroupParty,
        groupId: String,
        why: String,
    ) {
        assertNull(party.groups.group(groupId), "$why: the group record (its key and roster)")
        assertNull(party.party.messages.conversation(groupId), "$why: the group conversation")
        assertEquals(emptyList<Any>(), party.party.messages.messages(groupId), "$why: the group's message rows")
        assertEquals(emptySet<UUID>(), party.groups.distributions(groupId), "$why: the group's sender-key ids")
    }

    /** No 1:1 conversation and no message request exists on B — the disband never created or touched one. */
    private fun assertNoOneToOne(why: String) {
        assertNull(b.party.messages.findDirectConversation(A), "$why: a 1:1 conversation with the sender")
        val direct = b.party.messages.allConversations().filter { it.kind != ConversationKind.Group }
        assertEquals(emptyList<Any>(), direct, "$why: 1:1 conversations or requests on B")
    }

    /** Only these results reach no notification: never Stored/StoryStored/CallSignal (MessageNotifier's inputs). */
    private fun assertSilent(
        outcome: EnvelopeOutcome,
        why: String,
    ) {
        val result = (outcome as EnvelopeOutcome.Ack).result
        assertTrue(result is ReceiveResult.Ignored || result is ReceiveResult.GroupWiped, "$why: result $result")
    }

    @Test
    fun `a groupDisband whose GET answers 200 deletes nothing`() {
        val groupId = heldGroup()

        val outcome = disbandReachesB(groupId).single()

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome, "B's handling of an unconfirmed disband")
        assertHeld(groupId, rows = 1, why = "after a 200")
        assertEquals(emptyList<String>(), b.groups.disbandsPending(), "a 200 is answered, not pending")
        assertNoOneToOne("after a 200")
        assertSilent(outcome, "after a 200")
    }

    @Test
    fun `a groupDisband whose GET answers 404 wipes the group and creates no 1 to 1 conversation or request`() {
        val groupId = heldGroup()
        server.disband(groupId)

        val outcome = disbandReachesB(groupId).single()

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.GroupWiped), outcome, "B's handling of a confirmed disband")
        assertWiped(b, groupId, "after a 404")
        assertNoOneToOne("after a 404")
        assertSilent(outcome, "after a 404")
    }

    @Test
    fun `a groupDisband whose GET answers 403 is dropped and acknowledged with nothing deleted`() {
        val groupId = heldGroup()
        scriptGet(groupId) { FakeGroupServer.FORBIDDEN }

        val outcome = disbandReachesB(groupId).single()

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome, "B's handling of a 403")
        assertHeld(groupId, rows = 1, why = "after a 403")
        assertEquals(emptyList<String>(), b.groups.disbandsPending(), "a 403 is answered, not pending")
        assertNoOneToOne("after a 403")
        assertSilent(outcome, "after a 403")
    }

    @Test
    fun `a groupDisband whose GET fails on the network deletes nothing and is confirmed again on the next connect`() {
        val groupId = heldGroup()
        scriptGet(groupId) { throw IOException("offline") }

        val outcome = disbandReachesB(groupId).single()

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome, "B's handling of an offline GET")
        assertHeld(groupId, rows = 1, why = "after a network error")
        assertEquals(listOf(groupId), b.groups.disbandsPending(), "the confirmation waits for the next connect")
        assertEquals(0, b.inbound.retryPendingDisbands(), "a connect still offline wipes nothing")
        assertHeld(groupId, rows = 1, why = "after a second network error")
        assertEquals(listOf(groupId), b.groups.disbandsPending(), "still waiting after a failed retry")
        assertNoOneToOne("after a network error")
        assertSilent(outcome, "after a network error")

        relay.extraRoutes = serverRoutes
        server.disband(groupId)
        assertEquals(1, b.inbound.retryPendingDisbands(), "the next connect's confirmation")

        assertWiped(b, groupId, "after the retried GET answered 404")
        assertEquals(emptyList<String>(), b.groups.disbandsPending(), "nothing left to confirm")
        assertNoOneToOne("after the retry")
    }

    /** Each GET of a retry can wait out a timeout under the protocol lock, so a bad link stops the retry at once. */
    @Test
    fun `a connect's retry stops at the first unanswered GET and leaves the rest pending`() {
        val first = heldGroup()
        val second = heldGroup()
        val offline = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.GET && request.path.startsWith("/groups/")) {
                throw IOException("offline")
            }
            offline?.invoke(caller, device, request)
        }
        disbandReachesB(first)
        disbandReachesB(second)
        assertEquals(listOf(first, second).sorted(), b.groups.disbandsPending().sorted(), "both wait for a connect")
        val gets = { relay.calls.count { it.method == HttpMethod.GET && it.path.startsWith("/groups/") } }
        val before = gets()

        assertEquals(0, b.inbound.retryPendingDisbands(), "an offline connect's retry")

        assertEquals(1, gets() - before, "GET /groups/{id} requests one offline retry made")
        assertEquals(listOf(first, second).sorted(), b.groups.disbandsPending().sorted(), "both still pending")
    }

    @Test
    fun `a retried confirmation that answers 200 drops the pending disband with nothing deleted`() {
        val groupId = heldGroup()
        scriptGet(groupId) { throw IOException("offline") }
        disbandReachesB(groupId)
        relay.extraRoutes = serverRoutes

        assertEquals(0, b.inbound.retryPendingDisbands(), "the next connect's confirmation")

        assertHeld(groupId, rows = 1, why = "after the retried GET answered 200")
        assertEquals(emptyList<String>(), b.groups.disbandsPending(), "a 200 ends the wait")
    }

    @Test
    fun `a groupDisband for a group this device does not hold asks nothing and changes nothing`() {
        val stranger = GroupParty(D, relay, clock)
        val groupId = UUID.randomUUID().toString()
        val getsBefore = relay.calls.count { it.method == HttpMethod.GET && it.path == "/groups/$groupId" }

        assertEquals(SendResult.Sent, stranger.party.sender.send(B, Content.GroupDisband(groupId, now), now), "send")
        val outcome = relay.drain(B, 1).map(processor::process).single()

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome, "B's handling of an unknown group's disband")
        val getsAfter = relay.calls.count { it.method == HttpMethod.GET && it.path == "/groups/$groupId" }
        assertEquals(getsBefore, getsAfter, "GET /groups/{id} for a group B never held")
        assertNull(b.party.messages.findDirectConversation(D), "a 1:1 conversation or request with the stranger")
    }

    /** MSGR-11.230-ANDROID: like the SKDM gate, only an active member on record can make B ask the relay. */
    @Test
    fun `a groupDisband from a sender who is not an active member asks nothing and changes nothing`() {
        val groupId = heldGroup()
        val stranger = GroupParty(D, relay, clock)
        val gets = { relay.calls.count { it.method == HttpMethod.GET && it.path == "/groups/$groupId" } }
        val before = gets()

        assertEquals(SendResult.Sent, stranger.party.sender.send(B, Content.GroupDisband(groupId, now), now), "send")
        val outcome = relay.drain(B, 1).map(processor::process).single()

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome, "B's handling of a non-member's disband")
        assertEquals(0, gets() - before, "GET /groups/{id} requests a non-member's disband made")
        assertHeld(groupId, rows = 1, why = "after a non-member's disband")
        assertEquals(emptyList<String>(), b.groups.disbandsPending(), "a non-member's disband marked pending")
        assertNull(b.party.messages.findDirectConversation(D), "a 1:1 conversation or request with the stranger")
        assertNoOneToOne("after a non-member's disband")
        assertSilent(outcome, "after a non-member's disband")
    }

    /** MSGR-11.230-ANDROID: a disband already waiting for a connect costs no second GET (one timeout per document). */
    @Test
    fun `a groupDisband already pending asks no second GET and the retry still confirms it`() {
        val groupId = heldGroup()
        scriptGet(groupId) { throw IOException("offline") }
        val gets = { relay.calls.count { it.method == HttpMethod.GET && it.path == "/groups/$groupId" } }
        val before = gets()
        disbandReachesB(groupId)
        assertEquals(listOf(groupId), b.groups.disbandsPending(), "the first disband waits for a connect")
        val afterFirst = gets()

        val outcome = disbandReachesB(groupId).single()

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome, "B's handling of a repeated disband")
        assertEquals(1, afterFirst - before, "GET /groups/{id} requests the first disband made")
        assertEquals(0, gets() - afterFirst, "GET /groups/{id} requests the repeated disband made")
        assertEquals(listOf(groupId), b.groups.disbandsPending(), "still exactly one pending confirmation")
        assertHeld(groupId, rows = 1, why = "after a repeated disband")

        relay.extraRoutes = serverRoutes
        server.disband(groupId)
        assertEquals(1, b.inbound.retryPendingDisbands(), "the next connect's confirmation")
        assertWiped(b, groupId, "after the retried GET answered 404")
        assertEquals(emptyList<String>(), b.groups.disbandsPending(), "nothing left to confirm")
    }

    /**
     * A SenderKeyDistributionMessage only records its distribution id for a wipe when its groupId names a group this
     * device holds and its sender is an active member of it: otherwise any 1:1 sender could file another group's id
     * under a group it can get wiped, and that wipe would delete the other group's sender keys.
     */
    @Test
    fun `a sender-key distribution from a non-member or for an unknown group records nothing for a wipe`() {
        val groupId = heldGroup()
        assertEquals(1, b.groups.distributions(groupId).size, "A's own distribution id is recorded on B")
        val stranger = GroupParty(D, relay, clock)
        val foreignId = UUID.randomUUID()
        val unknownGroup = UUID.randomUUID().toString()
        val skdm =
            GroupSessionBuilder(stranger.party.protocol)
                .create(SignalProtocolAddress(D, 1), foreignId)
                .serialize()

        listOf(groupId, unknownGroup).forEach {
            val sent = stranger.party.sender.send(B, Content.SenderKeyDistribution(it, skdm), now)
            assertEquals(SendResult.Sent, sent, "the stranger's SKDM for $it")
        }
        relay.drain(B, 1).forEach(processor::process)

        assertEquals(1, b.groups.distributions(groupId).size, "ids recorded for B's group after a non-member's SKDM")
        assertTrue(foreignId !in b.groups.distributions(groupId), "the non-member's id filed under B's group")
        assertEquals(emptySet<UUID>(), b.groups.distributions(unknownGroup), "ids recorded for a group B never held")
    }

    @Test
    fun `a PATCH answering 404 for a held group wipes it the same way`() {
        val groupId = heldGroup()
        server.disband(groupId)

        val outcome = a.manager.editInfo(groupId, "Renamed", "")

        assertEquals(GroupFailure.NotFound, outcome, "A's PATCH after the disband")
        assertWiped(a, groupId, "after PATCH /groups/{id} answered 404")
    }

    @Test
    fun `a group send answering 404 for a held group wipes it the same way`() {
        val groupId = heldGroup()
        server.disband(groupId)

        val outcome = a.manager.send(groupId, "anyone?")

        assertEquals(GroupFailure.NotFound, outcome, "A's PUT /groups/{id}/messages after the disband")
        assertWiped(a, groupId, "after PUT /groups/{id}/messages answered 404")
    }

    @Test
    fun `an invite-link mint or a refresh answering 404 for a held group wipes it, never marks it left`() {
        val minted = heldGroup()
        server.disband(minted)
        assertEquals(GroupFailure.NotFound, a.manager.createInviteLink(minted), "A's invite-link mint")
        assertWiped(a, minted, "after POST /groups/{id}/invite-link answered 404")

        assertNull(b.manager.refresh(minted), "B's refresh of the disbanded group")
        assertWiped(b, minted, "after GET /groups/{id} answered 404")
    }

    @Test
    fun `a 403 still leaves the group read-only and an invite link's 404 wipes nothing`() {
        val groupId = heldGroup()
        scriptGet(groupId) { FakeGroupServer.FORBIDDEN }

        val left = b.manager.refresh(groupId)

        assertEquals(GroupStatus.Left, left?.status, "B's group after a 403")
        assertHeld(groupId, rows = 1, why = "after a 403 refresh")
        assertEquals(GroupFailure.NotFound, b.client.join("nolink"), "an unknown invite link")
        assertHeld(groupId, rows = 1, why = "after an invite link's 404")
        assertEquals(GroupInvitePreview.Expired, GroupInvitePreview.after(GroupFailure.NotFound), "the link preview")
    }

    @Test
    fun `a group envelope for a wiped group is acknowledged and dropped without recreating any row`() {
        val groupId = heldGroup()
        server.disband(groupId)
        disbandReachesB(groupId)
        assertWiped(b, groupId, "before the late envelope")
        val late =
            IncomingEnvelope(
                guid = UUID.randomUUID().toString(),
                type = "ciphertext",
                sourceAci = A,
                sourceDeviceId = 1,
                timestamp = now,
                content = Base64.getEncoder().encodeToString(ByteArray(48) { 7 }),
                groupId = groupId,
            )

        val outcome = processor.process(late)

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Ignored), outcome, "B's handling of the late group envelope")
        assertTrue(b.party.messages.isProcessed(late.guid), "the late envelope's guid is recorded, so it is acked")
        assertWiped(b, groupId, "after the late envelope")
        assertEquals(emptyList<Any>(), b.party.messages.allConversations(), "rows recreated on B")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val D = "0d000000-0000-4000-8000-00000000000d"
        const val NAME = "Tenants Union"
    }
}
