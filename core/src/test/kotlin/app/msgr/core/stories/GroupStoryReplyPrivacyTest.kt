package app.msgr.core.stories

import app.msgr.core.content.Content
import app.msgr.core.content.StoryContext
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupParty
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.stories.StoryReplyFixture.MARA
import app.msgr.core.stories.StoryReplyFixture.ME
import app.msgr.core.stories.StoryReplyFixture.STORY_AT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.5-ANDROID AC4: a reply to Mara's Tenants Union GROUP story is exactly ONE 1:1 text to Mara's aci with
 * `storyContext` — zero envelopes to the group (no PUT /groups/{id}/messages, no sender-key distribution, nothing to
 * the third member) — and viewing the story before replying sent nothing at all. Three members on real libsignal
 * stores over [FakeRelay] + [FakeGroupServer].
 */
class GroupStoryReplyPrivacyTest {
    private var now = STORY_AT
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val mara = GroupParty(MARA, relay, clock)
    private val me = GroupParty(ME, relay, clock)
    private val ines = GroupParty(INES, relay, clock)
    private val recorder = RecordingSender(me.party.sender)
    private val replies = StoryReplyFixture.replies(me.party, recorder, clock)

    @Test
    fun `a reply from a group story is one 1-1 text to the author, none to the group, and viewing sent nothing`() {
        val created = mara.manager.create("Tenants Union", "", listOf(ME, INES))
        val groupId = (created as GroupOutcome.Created).groupId
        me.pump()
        ines.pump()
        me.party.stories.insert(StoryReplyFixture.maraStory(groupId = groupId))
        now += 60_000
        val groupBatches = server.batches(groupId).size
        val beforeViewing = relay.calls.size

        val sections = StoryFormat.sections(me.party.stories.all(), now, { "Mara Okafor" }, { "Tenants Union" })
        val viewer = StoryViewer(sections, me.party.stories.all(), groupId, now)
        StoryViewer.shown(me.party.stories, checkNotNull(viewer.selection) { "the group story did not open" }.identity)
        assertEquals(emptyList<Any>(), relay.calls.drop(beforeViewing), "viewing submitted requests")

        val result = replies.first.reply(StoryIdentity(MARA, STORY_AT), "Count me in")
        now += 1_000
        replies.second.runDue(now)

        assertTrue(result is StoryReplyResult.Done, "reply was $result")
        val puts = StoryReplyFixture.messagePuts(relay, ME, beforeViewing)
        assertEquals(listOf("/messages/$MARA"), puts, "every PUT /messages after viewing")
        val groupCalls = relay.calls.drop(beforeViewing).filter { it.path.startsWith("/groups/") }
        assertEquals(emptyList<Any>(), groupCalls.map { it.toString() }, "group requests")
        assertEquals(groupBatches, server.batches(groupId).size, "group batches")
        val sent = recorder.sent.single()
        assertEquals(MARA, sent.peerAci, "addressed to")
        assertEquals(StoryContext(MARA, STORY_AT), (sent.content as Content.Text).storyContext, "storyContext")
        val direct = checkNotNull(me.party.messages.findDirectConversation(MARA)) { "no 1:1 conversation with Mara" }
        assertEquals(listOf("Count me in"), me.party.messages.messages(direct.id).map { it.body }, "1:1 rows")
        assertEquals(emptyList<String?>(), me.party.messages.messages(groupId).map { it.body }, "group rows")
        assertEquals(emptyList<ReceiveResult>(), ines.pump(), "what the third member received")
        val maraGot = mara.pump()
        assertTrue(maraGot.single() is ReceiveResult.Stored, "Mara received $maraGot")
    }

    private companion object {
        const val INES = "00000000-0000-4000-8000-0000000000c3"
    }
}
