package app.msgr.core.groups

import app.msgr.core.messaging.FakeRelay
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.2-ANDROID: a roster change answered 409 is rebuilt from the relay's current roster before its one retry, so a
 * full-replacement roster from a stale record never re-adds a member another admin just removed, and that member is
 * never sent the rotated group key.
 */
class GroupRosterRebaseTest {
    private val clock = { T0 }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)
    private val d = GroupParty(D, relay, clock)

    private fun createGroup(): String {
        val created = a.manager.create("Tenants Union", "", listOf(B, C, D))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        val groupId = (created as GroupOutcome.Created).groupId
        listOf(b, c, d).forEach { it.pump() }
        return groupId
    }

    /** Another admin removed [aci] on the relay: the roster loses it and the revision moves on. */
    private fun removedElsewhere(
        groupId: String,
        aci: String,
    ) {
        val group = server.groups.getValue(groupId)
        group.members.remove(aci)
        group.revision += 1
    }

    private fun patches(groupId: String): List<PatchGroupRequest> = relay.calls
        .filter { it.method == HttpMethod.PATCH && it.path == "/groups/$groupId" }
        .map { GroupsJson.decodeFromString<PatchGroupRequest>(checkNotNull(it.request.jsonBody)) }

    private fun oneToOneCallsTo(aci: String): Int = relay.calls.count {
        it.method == HttpMethod.PUT && it.path == "/messages/$aci"
    }

    @Test
    fun `remove from a stale roster retries with the relay's roster and sends D no group key`() {
        val groupId = createGroup()
        removedElsewhere(groupId, D)
        val staleRevision = checkNotNull(a.groups.group(groupId)).revision
        val toD = oneToOneCallsTo(D)

        val removed = a.manager.remove(groupId, C)

        assertTrue(removed is GroupOutcome.Patched, "remove answered $removed")
        val sent = patches(groupId)
        assertEquals(listOf(staleRevision, staleRevision + 1), sent.map { it.revision }, "PATCH revisions")
        val retried = checkNotNull(sent.last().members).map { it.aci }.toSet()
        assertEquals(setOf(A, B), retried, "the retried roster")
        assertEquals(setOf(A, B), server.groups.getValue(groupId).members.keys, "the relay's roster")
        assertEquals(toD, oneToOneCallsTo(D), "1:1 sends to D after the remove")
        val stored = checkNotNull(a.groups.group(groupId))
        assertEquals(setOf(A, B), stored.members.map { it.aci }.toSet(), "A's stored roster")
        assertEquals(server.groups.getValue(groupId).revision, stored.revision, "A's stored revision")
    }

    @Test
    fun `a roster change whose target is already gone gives up with RevisionConflict and no retry`() {
        val groupId = createGroup()
        removedElsewhere(groupId, C)
        val before = patches(groupId).size

        val removed = a.manager.remove(groupId, C)

        assertEquals(GroupFailure.RevisionConflict, removed, "remove of a member already gone")
        assertEquals(before + 1, patches(groupId).size, "PATCH requests: ${patches(groupId).size - before}")
        assertEquals(setOf(A, B, D), server.groups.getValue(groupId).members.keys, "the relay's roster")
    }

    @Test
    fun `addMembers from a stale roster keeps another admin's removal`() {
        val groupId = createGroup()
        removedElsewhere(groupId, D)
        val e = GroupParty(E, relay, clock)

        val added = a.manager.addMembers(groupId, listOf(e.aci))

        assertTrue(added is GroupOutcome.Patched, "addMembers answered $added")
        assertEquals(setOf(A, B, C, E), server.groups.getValue(groupId).members.keys, "the relay's roster")
        assertEquals(setOf(A, B, C, E), a.groups.group(groupId)?.members?.map { it.aci }?.toSet(), "A's roster")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val D = "0d000000-0000-4000-8000-00000000000d"
        const val E = "0e000000-0000-4000-8000-00000000000e"
    }
}
