package app.msgr.core.groups

import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.SendResult
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.2-ANDROID AC5: opening https://<base>/g/abc issues POST /groups/join/abc; a {"role": "pending"} reply leaves
 * the conversation pendingApproval, where send() is NotAllowed without any request. msgr://g/<id> parses the same way.
 */
class GroupLinkJoinTest {
    private val transport =
        RecordingTransport(FakeGroupServer.ok("""{"id":"$GROUP","role":"pending","revision":3}"""))
    private val messages = InMemoryMessageStore()
    private val store = InMemoryGroupStore(messages)
    private val client = GroupClient(transport)
    private val oneToOne = ContentSender { _, _, _ -> SendResult.Sent }
    private val sender =
        GroupSender(NoProtocol.store, store, client, oneToOne, SELF, ownSessions = NoProtocol.ownSessions)
    private val manager = GroupManager(store, messages, client, sender, oneToOne, SELF, { 1L })

    @Test
    fun `the link posts groups-join-abc, a pending reply is pendingApproval, and send is NotAllowed with no request`() {
        val linkId = checkNotNull(GroupLinks.linkId("$BASE/g/abc", BASE)) { "the https link did not parse" }

        val joined = manager.joinByLink(linkId)

        assertEquals(GroupOutcome.Joined(GROUP, pending = true), joined, "the join")
        val join = transport.requests.single()
        assertEquals(HttpMethod.POST, join.method, "method")
        assertEquals("/groups/join/abc", join.path, "path")
        val record = checkNotNull(store.group(GROUP)) { "no group stored" }
        assertEquals(GroupStatus.PendingApproval, record.status, "status")
        assertEquals(GroupComposerMode.PendingApproval, GroupInfoRules.composerMode(record, SELF), "composer")
        assertEquals(GroupRecord.UNTITLED, messages.conversation(GROUP)?.title, "the pending conversation")

        val sent = manager.send(GROUP, "hello?")

        assertEquals(GroupFailure.NotAllowed, sent, "send while pending")
        assertEquals(1, transport.requests.size, "requests after send: ${transport.requests}")
        assertTrue(messages.messages(GROUP).isEmpty(), "a refused message was stored")
    }

    @Test
    fun `msgr-g and https links parse to the same id, and anything else is not an invite`() {
        assertEquals("abc", GroupLinks.linkId("msgr://g/abc", BASE), "msgr scheme")
        assertEquals("abc", GroupLinks.linkId("$BASE/g/abc", "$BASE/"), "a trailing slash on the base")
        val withPath = GroupLinks.linkId("https://msgr.example/app/g/abc", "https://msgr.example/app")
        assertEquals("abc", withPath, "a base path")
        assertEquals("$BASE/g/abc", GroupLinks.shareUrl("$BASE/", "abc"), "the share URL")
        listOf(
            "https://evil.example/g/abc",
            "http://msgr.example/g/abc",
            "$BASE/u/abc",
            "$BASE/g/",
            "$BASE/g/abc/extra",
            "$BASE/g/abc?x=1",
            "$BASE/g/abc#frag",
            "$BASE/g/a%2Fb",
            "msgr://u/abc",
            "msgr://g/",
            "not a link",
        ).forEach { assertNull(GroupLinks.linkId(it, BASE), "'$it' parsed as an invite") }
    }

    @Test
    fun `a member reply joins actively and an unknown link is NotFound`() {
        val member = RecordingTransport(FakeGroupServer.ok("""{"id":"$GROUP","role":"member","revision":3}"""))
        val memberClient = GroupClient(member)
        val memberSender =
            GroupSender(NoProtocol.store, store, memberClient, oneToOne, SELF, ownSessions = NoProtocol.ownSessions)
        val memberManager =
            GroupManager(store, messages, memberClient, memberSender, oneToOne, SELF, { 1L })

        assertEquals(GroupOutcome.Joined(GROUP, pending = false), memberManager.joinByLink("abc"), "the join")
        assertEquals(GroupStatus.Active, store.group(GROUP)?.status, "status after a member join")
        assertEquals(listOf("/groups/join/abc", "/groups/$GROUP"), member.requests.map { it.path }, "requests")

        val missing = GroupClient(RecordingTransport(FakeGroupServer.NOT_FOUND))
        assertEquals(GroupFailure.NotFound, missing.join("abc"), "an unknown link")
        val full = GroupClient(RecordingTransport(app.msgr.core.registration.HttpResponse(409, "{}")))
        assertEquals(GroupFailure.GroupFull, full.join("abc"), "a full group")
    }

    private companion object {
        const val BASE = "https://msgr.example"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val SELF = "0b000000-0000-4000-8000-00000000000b"
    }
}
