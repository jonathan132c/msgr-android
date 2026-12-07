package app.msgr.core.groups

import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.SendResult
import app.msgr.core.registration.HttpResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.13-ANDROID AC4: a stubbed 410 from the join lookup (POST /groups/join/{linkId}) is the typed InviteExpired —
 * not Rejected(410), not GroupFull, not NotFound — and the camera's group preview then says expired and offers no Join,
 * for good; so does the 404 the relay answers today for a reset (or unknown) link; a 200 joins, and any other failure
 * keeps Join on offer.
 */
class GroupInviteExpiredTest {
    private val messages = InMemoryMessageStore()
    private val store = InMemoryGroupStore(messages)
    private val oneToOne = ContentSender { _, _, _ -> SendResult.Sent }

    private fun manager(transport: RecordingTransport): GroupManager {
        val client = GroupClient(transport)
        val sender = GroupSender(NoProtocol.store, store, client, oneToOne, SELF, ownSessions = NoProtocol.ownSessions)
        return GroupManager(store, messages, client, sender, oneToOne, SELF, { 1L })
    }

    @Test
    fun `a 410 from the join lookup is InviteExpired, and the preview drops Join for good`() {
        val transport = RecordingTransport(HttpResponse(410, """{"error":{"code":"GONE"}}"""))

        val outcome = manager(transport).joinByLink("abc")

        assertEquals(GroupFailure.InviteExpired, outcome, "the join lookup's 410")
        assertEquals(listOf("/groups/join/abc"), transport.requests.map { it.path }, "requests")
        assertNull(store.group(GROUP), "an expired invite stored a group")
        val preview = GroupInvitePreview.after(outcome)
        assertEquals(GroupInvitePreview.Expired, preview, "the preview")
        assertFalse(preview.showsJoin, "an expired preview still offers Join")
    }

    @Test
    fun `410, 409, 404 and another refusal are four different outcomes`() {
        fun join(status: Int) = GroupClient(RecordingTransport(HttpResponse(status, "{}"))).join("abc")

        assertEquals(GroupFailure.InviteExpired, join(410), "410")
        assertEquals(GroupFailure.GroupFull, join(409), "409")
        assertEquals(GroupFailure.NotFound, join(404), "404")
        assertEquals(GroupFailure.Rejected(500), join(500), "500")
    }

    @Test
    fun `a 404 from the join lookup - the relay's answer for a reset link - is expired too, with no Join`() {
        val transport = RecordingTransport(HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}"""))

        val outcome = manager(transport).joinByLink("abc")

        assertEquals(GroupFailure.NotFound, outcome, "the join lookup's 404")
        val preview = GroupInvitePreview.after(outcome)
        assertEquals(GroupInvitePreview.Expired, preview, "a reset link's preview")
        assertFalse(preview.showsJoin, "a reset link's preview still offers Join")
    }

    @Test
    fun `a 200 joins with no Join left, and a failed join offers Join again`() {
        val ok = RecordingTransport(FakeGroupServer.ok("""{"id":"$GROUP","role":"pending","revision":3}"""))

        val joined = GroupInvitePreview.after(manager(ok).joinByLink("abc"))

        assertEquals(GroupInvitePreview.Joined(GROUP, pending = true), joined, "a pending join")
        assertFalse(joined.showsJoin, "Join offered after joining")
        assertTrue(GroupInvitePreview.Ready.showsJoin, "Join is offered before any join")
        assertFalse(GroupInvitePreview.Joining.showsJoin, "Join offered while a join is in flight")
        val failed = GroupInvitePreview.after(GroupFailure.NetworkUnavailable)
        assertEquals(GroupInvitePreview.Failed, failed, "offline")
        assertTrue(failed.showsJoin, "a failed join no longer offers Join")
        assertEquals(GroupInvitePreview.Failed, GroupInvitePreview.after(null), "no runtime")
    }

    private companion object {
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val SELF = "0b000000-0000-4000-8000-00000000000b"
    }
}
