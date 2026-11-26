package app.msgr.core.stories

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.StoryContext
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoredStoryQuote
import app.msgr.core.messaging.StoryQuoteKind
import app.msgr.core.stories.StoryReplyFixture.MARA
import app.msgr.core.stories.StoryReplyFixture.ME
import app.msgr.core.stories.StoryReplyFixture.STORY_AT
import app.msgr.core.stories.StoryReplyFixture.STORY_BODY
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.5-ANDROID AC1: "Count me in" from the reply bar is exactly ONE 1:1 text to Mara's aci carrying her story's
 * `storyContext`, byte-identical to iOS's `story-reply` vector, and the sender's row keeps the quote the bubble reads
 * as "Story · First tomatoes of the year. Bring a bag Saturday."; Mara's device keeps it as a reply to her own story.
 */
class StoryReplySendTest {
    private var now = STORY_AT + 60_000
    private val relay = FakeRelay()
    private val me = Party(ME, relay, { now })
    private val mara = Party(MARA, relay, { now })
    private val recorder = RecordingSender(me.sender)
    private val replies = StoryReplyFixture.replies(me, recorder) { now }

    @Test
    fun `a reply is one text to the author with storyContext, byte for byte the iOS vector`() {
        me.messages.directConversation(MARA, now)
        mara.messages.directConversation(ME, now)
        me.stories.insert(StoryReplyFixture.maraStory())
        val baseline = relay.calls.size

        val result = replies.first.reply(StoryIdentity(MARA, STORY_AT), "Count me in")
        assertTrue(result is StoryReplyResult.Done, "reply was $result")
        assertEquals(emptyList<String>(), StoryReplyFixture.messagePuts(relay, ME, baseline), "queueing sent")
        now += 1_000
        replies.second.runDue(now)

        assertEquals(listOf("/messages/$MARA"), StoryReplyFixture.messagePuts(relay, ME, baseline), "PUT batches")
        val sent = recorder.sent.single()
        assertEquals(MARA, sent.peerAci, "addressed to")
        val text = sent.content as Content.Text
        assertEquals("Count me in", text.body, "body")
        assertEquals(StoryContext(MARA, STORY_AT), text.storyContext, "storyContext")
        // The vector names its own author and times: the sent document with those swapped in is byte-identical.
        val asVector =
            text.copy(timestamp = VECTOR_SENT_AT, storyContext = StoryContext(VECTOR_AUTHOR, VECTOR_STORY_AT))
        assertEquals(StoryReplyFixture.vector("story-reply"), ContentCodec.encodeJson(asVector), "the sent bytes")

        val row = me.messages.message((result as StoryReplyResult.Done).messageId)
        assertEquals(MessageStatus.Sent, row?.status, "sender's row status")
        val expires = STORY_AT + StoryRules.LIFETIME_MS
        val quote = StoredStoryQuote(MARA, STORY_AT, StoryQuoteKind.Text, STORY_BODY, expires)
        assertEquals(quote, row?.storyQuote, "the sender's quote source")
    }

    @Test
    fun `the author keeps the reply's quote of her own story, and a reply naming another author stays plain text`() {
        me.messages.directConversation(MARA, now)
        mara.messages.directConversation(ME, now)
        me.stories.insert(StoryReplyFixture.maraStory())
        mara.stories.insert(StoryReplyFixture.maraStory())
        replies.first.reply(StoryIdentity(MARA, STORY_AT), "Count me in")
        now += 1_000
        replies.second.runDue(now)
        val elsewhere = Content.Text(now, "about Ines", storyContext = StoryContext(INES, STORY_AT))
        me.sender.send(MARA, elsewhere, now)

        val results = mara.pump()

        val stored =
            results.filterIsInstance<ReceiveResult.Stored>().map { checkNotNull(mara.messages.message(it.messageId)) }
        assertEquals(listOf("Count me in", "about Ines"), stored.map { it.body }, "stored bodies")
        assertEquals(StoryQuoteKind.Text, stored[0].storyQuote?.kind, "own story quote ${stored[0].storyQuote}")
        assertEquals(STORY_BODY, stored[0].storyQuote?.excerpt, "excerpt")
        assertEquals(null, stored[1].storyQuote, "a reply to someone else's story kept a quote")
    }

    @Test
    fun `a blank reply, the account's own story and a blocked author send nothing and store nothing`() {
        val conversation = me.messages.directConversation(MARA, now)
        val baseline = relay.calls.size

        val blank = replies.first.reply(StoryIdentity(MARA, STORY_AT), "   ")
        val own = replies.first.reply(StoryIdentity(ME, STORY_AT), "hi")
        me.messages.setBlocked(MARA, blocked = true, now = now)
        val blocked = replies.first.reply(StoryIdentity(MARA, STORY_AT), "hi")
        now += 20_000
        replies.second.runDue(now)

        val refused = listOf(blank, own, blocked).map { it is StoryReplyResult.Refused }
        assertEquals(listOf(true, true, true), refused, "results $blank $own $blocked")
        assertEquals(emptyList<SentDocument>(), recorder.sent, "documents sent")
        assertEquals(0, me.messages.messages(conversation.id).size, "rows stored")
        assertEquals(emptyList<String>(), StoryReplyFixture.messagePuts(relay, ME, baseline), "PUT batches")
    }

    private companion object {
        const val INES = "00000000-0000-4000-8000-0000000000c3"
        const val VECTOR_AUTHOR = "00000000-0000-4000-8000-000000000011"
        const val VECTOR_STORY_AT = 1_767_303_000_000L
        const val VECTOR_SENT_AT = 1_767_312_000_000L
    }
}
