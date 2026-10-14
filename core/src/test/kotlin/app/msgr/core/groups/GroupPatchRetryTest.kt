package app.msgr.core.groups

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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

    private companion object {
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
    }
}
