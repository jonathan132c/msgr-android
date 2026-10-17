package app.msgr.core.groups

import app.msgr.core.messaging.FakeRelay
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * MSGR-6.2-ANDROID AC2: PATCH /groups/{id} answered 409 {"revision": 7} is retried exactly once at revision 7, and a
 * second 409 surfaces [GroupFailure.RevisionConflict] — a value, with no third request.
 */
class GroupPatchRetryTest {
    private val change = GroupChange(inviteLinkApproval = true)

    private fun revisions(transport: RecordingTransport): List<Int> = transport.requests.map {
        GroupsJson.decodeFromString<PatchGroupRequest>(checkNotNull(it.jsonBody)).revision
    }

    @Test
    fun `a 409 carrying revision 7 is retried exactly once with revision 7`() {
        val transport = RecordingTransport(FakeGroupServer.conflict(7), HttpResponse(200, """{"revision":8}"""))

        val outcome = GroupClient(transport).patch(GROUP, 5, change)

        assertEquals(GroupOutcome.Patched(8), outcome, "the patch")
        assertEquals(2, transport.requests.size, "requests: ${transport.requests}")
        assertEquals(listOf(5, 7), revisions(transport), "revisions sent")
        transport.requests.forEach {
            assertEquals(HttpMethod.PATCH, it.method, "method of $it")
            assertEquals("/groups/$GROUP", it.path, "path of $it")
        }
        val retried = GroupsJson.decodeFromString<PatchGroupRequest>(checkNotNull(transport.requests[1].jsonBody))
        assertEquals(true, retried.inviteLinkApproval, "the retry carries the same change")
        assertNull(retried.members, "the retry invented a roster")
    }

    @Test
    fun `a second 409 surfaces RevisionConflict with no third request`() {
        val transport = RecordingTransport(FakeGroupServer.conflict(7), FakeGroupServer.conflict(9))

        val outcome = GroupClient(transport).patch(GROUP, 5, change)

        assertEquals(GroupFailure.RevisionConflict, outcome, "the patch")
        assertEquals(listOf(5, 7), revisions(transport), "revisions sent")
    }

    @Test
    fun `a 409 without a revision, a 403 and no response are typed failures`() {
        assertEquals(
            GroupFailure.InvalidResponse,
            GroupClient(RecordingTransport(HttpResponse(409, "{}"))).patch(GROUP, 1, change),
            "a 409 without a revision",
        )
        assertEquals(
            GroupFailure.NotAllowed,
            GroupClient(RecordingTransport(FakeGroupServer.FORBIDDEN)).patch(GROUP, 1, change),
            "a 403",
        )
        val offline =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse = throw IOException("offline")
            }
        assertEquals(GroupFailure.NetworkUnavailable, GroupClient(offline).patch(GROUP, 1, change), "no response")
    }

    @Test
    fun `a state over 64 KiB is refused before any request`() {
        val transport = RecordingTransport()
        val big = GroupChange(stateCiphertext = ByteArray(GroupStateCipher.MAX_CIPHERTEXT_BYTES + 1))

        assertEquals(GroupFailure.StateTooLarge, GroupClient(transport).patch(GROUP, 1, big), "the patch")
        assertEquals(
            GroupFailure.StateTooLarge,
            GroupClient(transport).create(emptyList(), checkNotNull(big.stateCiphertext), GroupPermissions(), false),
            "the create",
        )
        assertEquals(0, transport.requests.size, "requests: ${transport.requests}")
    }

    /**
     * A full-roster change is never replayed over a roster another admin just changed: admin B removes D, then admin A
     * (still at the older revision) removes C. A's 409 retry must be rebuilt from the relay's roster, so D stays
     * removed and is never sent the rotated group key.
     */
    @Test
    fun `a roster change retried after a 409 is rebuilt from the relay's roster and never re-adds a removed member`() {
        var now = 1_700_000_000_000L
        val clock = { now }
        val relay = FakeRelay()
        val server = FakeGroupServer(relay)
        val a = GroupParty(A, relay, clock)
        val b = GroupParty(B, relay, clock)
        val c = GroupParty(C, relay, clock)
        val d = GroupParty(D, relay, clock)
        val groupId = (a.manager.create("Tenants Union", "", listOf(B, C, D)) as GroupOutcome.Created).groupId
        assertTrue(a.manager.makeAdmin(groupId, B) is GroupOutcome.Patched, "B made admin")
        listOf(b, c, d).forEach { it.pump() }
        assertEquals(GroupRole.Admin, b.manager.refresh(groupId)?.roleOf(B), "B's view of its role")
        now += 1_000

        assertTrue(b.manager.remove(groupId, D) is GroupOutcome.Patched, "B removed D")
        d.pump()
        val stale = checkNotNull(a.groups.group(groupId)).revision
        val removed = a.manager.remove(groupId, C)

        assertTrue(removed is GroupOutcome.Patched, "A's remove after the conflict answered $removed")
        val roster = server.groups.getValue(groupId).members.keys
        assertEquals(setOf(A, B), roster, "the relay's roster after A's retry")
        val patches =
            relay.calls
                .filter { it.method == HttpMethod.PATCH && it.path == "/groups/$groupId" }
                .map { GroupsJson.decodeFromString<PatchGroupRequest>(checkNotNull(it.request.jsonBody)) }
                .takeLast(2)
        assertEquals(stale, patches.first().revision, "A's first PATCH revision")
        val retried = checkNotNull(patches.last().members).map { it.aci }.toSet()
        assertFalse(D in retried, "A's retry re-sent D on the roster: $retried")
        assertEquals(setOf(A, B), a.groups.group(groupId)?.activeMembers?.map { it.aci }?.toSet(), "A's record")
        assertTrue(relay.pending(D, 1).isEmpty(), "D was sent ${relay.pending(D, 1).size} envelopes after removal")
    }

    private companion object {
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val D = "0d000000-0000-4000-8000-00000000000d"
    }
}
