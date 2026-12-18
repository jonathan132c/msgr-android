package app.msgr.core.stories

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.StoryFont
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupParty
import app.msgr.core.groups.GroupReceiver
import app.msgr.core.groups.GroupStatus
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.registration.HttpMethod
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import java.util.Base64

/**
 * MSGR-23.8-ANDROID AC3 over the [FakeRelay] + [FakeGroupServer] harness with real libsignal members: a story posted
 * to "Tenants Union" is ONE sender-key send to PUT /groups/{id}/messages — every item typed `story`, the document
 * carrying the group's id — and a member's real receiver stores it as a group story; there are no 1:1 story envelopes.
 */
// UnusedPrivateProperty: the group server only has to be registered with the relay.
@Suppress("UnusedPrivateProperty")
class GroupStorySendTest {
    private val clock = { T0 }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)
    private val stories = InMemoryStoryStore()

    private val publisher =
        StoryPublisher(
            A,
            a.party.sender,
            { id, story -> a.sender.send(id, story, story.timestamp) == GroupOutcome.Done },
            InMemoryStoryListStore(),
            clock,
        )

    /** B's receive path as :app wires it, with the story gate over B's own stories and group records. */
    private val bReceiver: MessageReceiver by lazy {
        val gate = StoryReceiver(stories, b.party.messages, b.groups, { true }, b.party.logger)
        val groupInbound =
            GroupReceiver(
                b.party.protocol,
                b.groups,
                b.party.messages,
                b.manager,
                b.client,
                B,
                clock,
                b.party.logger,
                b.typing,
                wiper = b.wiper,
                stories = gate,
            )
        MessageReceiver(
            b.party.protocol,
            b.party.protocol,
            b.party.messages,
            b.party.sender,
            b.typing,
            object : MessagingPrefs {},
            B,
            clock,
            logger = b.party.logger,
            groups = groupInbound,
        )
    }

    /** A "Tenants Union" of A, B and C whose sender keys are already distributed, with the request log cleared. */
    private fun tenantsUnion(): String {
        val created = a.manager.create("Tenants Union", "", listOf(B, C))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        val id = (created as GroupOutcome.Created).groupId
        b.pump()
        c.pump()
        assertEquals(GroupOutcome.Done, a.sender.send(id, Content.Text(T0 - 1, "warm up"), T0 - 1), "warm-up send")
        b.pump()
        c.pump()
        relay.calls.clear()
        return id
    }

    private fun post(groupId: String): StoryPublishResult {
        val draft = StoryDraft.Text(BODY, "#1F5F8B", StoryFont.Display)
        val publication = StoryPublication(draft, Audience.Group(groupId))
        return runBlocking { publisher.publish(publication, a.party.messages.allConversations()) }
    }

    @Test
    fun `a group story is one group send with every item typed story and the groupId in the document`() {
        val id = tenantsUnion()
        val batches = server.batches(id).size

        val result = post(id)

        assertTrue(result is StoryPublishResult.Posted, "result $result")
        assertEquals(batches + 1, server.batches(id).size, "PUT /groups/{id}/messages batches")
        val items = server.batches(id).last().messages
        assertEquals(setOf(EnvelopeType.STORY), items.map { it.type }.toSet(), "item types")
        val plaintext = GroupCipher(c.party.protocol, SignalProtocolAddress(A, 1))
            .decrypt(Base64.getDecoder().decode(items.map { it.content }.toSet().single()))
        val json = String(ContentCodec.unpad(plaintext), Charsets.UTF_8)
        assertTrue("\"groupId\":\"$id\"" in json, "the document names the group: $json")
        assertTrue(json.startsWith("""{"v":1,"kind":"story","timestamp":$T0,"""), "the document: $json")
    }

    @Test
    fun `a member receives it as a stored group story and nothing goes out one to one`() {
        val id = tenantsUnion()

        post(id)

        val outcomes = relay.drain(B, 1).map { bReceiver.process(it) }
        assertEquals(listOf<ReceiveResult>(ReceiveResult.StoryStored(A, T0)), outcomes, "B's receive results")
        assertEquals(id, stories.all().single().groupId, "the stored story's group")
        val mine = relay.calls.filter { it.callerAci == A }
        assertTrue(mine.none { it.path.startsWith("/messages/") }, "1:1 requests after setup: $mine")
        assertEquals(1, mine.count { it.method == HttpMethod.PUT && it.path == "/groups/$id/messages" }, "group PUTs")
        assertTrue(mine.none { it.path.startsWith("/keys") }, "key fetches after setup: $mine")
    }

    @Test
    fun `a group this account cannot post to fails and sends nothing`() {
        val id = tenantsUnion()
        a.groups.putGroup(checkNotNull(a.groups.group(id)).copy(status = GroupStatus.Left))

        val result = post(id)

        assertEquals(StoryPublishResult.Failed(StoryPublishFailure.Delivery), result, "result")
        assertTrue(relay.calls.none { it.method == HttpMethod.PUT }, "requests after a refused group send")
    }

    private companion object {
        const val T0 = 1_767_225_600_000L
        const val BODY = "Tenants Union meeting Thursday at 7. Bring the lease."
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
    }
}
