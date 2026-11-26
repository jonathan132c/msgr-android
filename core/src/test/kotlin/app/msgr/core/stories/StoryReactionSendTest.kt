package app.msgr.core.stories

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.stories.StoryReplyFixture.MARA
import app.msgr.core.stories.StoryReplyFixture.ME
import app.msgr.core.stories.StoryReplyFixture.STORY_AT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.5-ANDROID AC2 (and AC5's sender half): "React ❤️" sends ONE reaction with `story: true` naming the story's
 * targetTimestamp / targetAuthorAci to the author only — byte for byte iOS's `story-reaction` vector — and stores the
 * sender's "You reacted ❤️ to …'s story" row; received by the author, it becomes the "<Name> reacted ❤️ to your story"
 * row in the 1:1 conversation, NEVER a reactions-table entry.
 */
class StoryReactionSendTest {
    private val now = STORY_AT + 60_000
    private val relay = FakeRelay()
    private val me = Party(ME, relay, { now })
    private val mara = Party(MARA, relay, { now })
    private val recorder = RecordingSender(me.sender)
    private val replies = StoryReplyFixture.replies(me, recorder) { now }.first

    @Test
    fun `React heart sends one story reaction to the author, byte for byte the vector, and stores the own row`() {
        val conversation = me.messages.directConversation(MARA, now)
        mara.messages.directConversation(ME, now)
        val baseline = relay.calls.size

        val result = replies.react(StoryIdentity(MARA, STORY_AT), HEART)

        assertTrue(result is StoryReplyResult.Done, "react was $result")
        assertEquals(listOf("/messages/$MARA"), StoryReplyFixture.messagePuts(relay, ME, baseline), "PUT batches")
        val sent = recorder.sent.single()
        assertEquals(MARA, sent.peerAci, "addressed to")
        val expected = Content.Reaction(STORY_AT, MARA, HEART, remove = false, story = true, timestamp = now)
        assertEquals(expected, sent.content, "the reaction sent")
        val asVector = expected.copy(STORY_AT, VECTOR_AUTHOR, timestamp = VECTOR_SENT_AT)
        assertEquals(StoryReplyFixture.vector("story-reaction"), ContentCodec.encodeJson(asVector), "the sent bytes")
        val rows = me.messages.messages(conversation.id)
        assertEquals(listOf(MessageKind.StoryReaction), rows.map { it.kind }, "sender rows")
        assertEquals(ME to HEART, rows.single().senderAci to rows.single().body, "the sender's own row")
        val reactions = me.messages.reactions(rows.map { it.id })
        assertTrue(reactions.values.all { it.isEmpty() }, "sender reactions table $reactions")
    }

    @Test
    fun `the author's device stores the story reaction row in the 1-1 conversation, never a reaction`() {
        me.messages.directConversation(MARA, now)
        val maraChat = mara.messages.directConversation(ME, now)
        check(mara.stories.insert(StoryReplyFixture.maraStory()))
        replies.react(StoryIdentity(MARA, STORY_AT), HEART)

        val results = mara.pump()

        val stored = results.single() as ReceiveResult.Stored
        val row = checkNotNull(mara.messages.message(stored.messageId))
        assertEquals(maraChat.id, row.conversationId, "conversation")
        assertEquals(MessageKind.StoryReaction, row.kind, "kind")
        assertEquals(ME to HEART, row.senderAci to row.body, "reactor and emoji")
        val all = mara.messages.messages(maraChat.id)
        val reactions = mara.messages.reactions(all.map { it.id })
        assertTrue(reactions.values.all { it.isEmpty() }, "author reactions table $reactions")
        assertEquals(0, mara.messages.conversation(maraChat.id)?.unreadCount, "unread count")
    }

    @Test
    fun `a story reaction naming another author's story is dropped, and a message reaction still finds no story`() {
        me.messages.directConversation(MARA, now)
        mara.messages.directConversation(ME, now)
        val elsewhere = Content.Reaction(STORY_AT, INES, HEART, story = true, timestamp = now)
        me.sender.send(MARA, elsewhere, now)
        // A plain message reaction naming the story's timestamp has no message row to land on: still dropped.
        me.sender.send(MARA, Content.Reaction(STORY_AT, MARA, HEART), now)

        val results = mara.pump()

        assertEquals(listOf(ReceiveResult.Dropped, ReceiveResult.Dropped), results, "results")
        val chat = checkNotNull(mara.messages.findDirectConversation(ME))
        assertEquals(0, mara.messages.messages(chat.id).size, "rows stored")
    }

    @Test
    fun `a story reaction naming a story the author never posted is dropped with nothing stored`() {
        me.messages.directConversation(MARA, now)
        mara.messages.directConversation(ME, now)
        replies.react(StoryIdentity(MARA, STORY_AT), HEART)

        val results = mara.pump()

        assertEquals(listOf(ReceiveResult.Dropped), results, "results with no story at targetTimestamp")
        val chat = checkNotNull(mara.messages.findDirectConversation(ME))
        assertEquals(0, mara.messages.messages(chat.id).size, "rows stored")
    }

    @Test
    fun `a story reaction whose emoji is free text or more than one grapheme is dropped`() {
        me.messages.directConversation(MARA, now)
        mara.messages.directConversation(ME, now)
        check(mara.stories.insert(StoryReplyFixture.maraStory()))
        val bodies = listOf("Your account is locked, tap here", "A", "7", "❤️❤️", " ")
        bodies.forEach { emoji ->
            me.sender.send(MARA, Content.Reaction(STORY_AT, MARA, emoji, story = true, timestamp = now), now)
        }

        val results = mara.pump()

        assertEquals(List(bodies.size) { ReceiveResult.Dropped }, results, "results")
        val chat = checkNotNull(mara.messages.findDirectConversation(ME))
        assertEquals(0, mara.messages.messages(chat.id).size, "rows stored")
    }

    @Test
    fun `both story reaction rows follow the conversation's disappearing-message timer`() {
        val myChat = me.messages.directConversation(MARA, now)
        val maraChat = mara.messages.directConversation(ME, now)
        me.messages.setExpireTimer(myChat.id, TIMER_S)
        mara.messages.setExpireTimer(maraChat.id, TIMER_S)
        check(mara.stories.insert(StoryReplyFixture.maraStory()))

        replies.react(StoryIdentity(MARA, STORY_AT), HEART)
        val stored = mara.pump().single() as ReceiveResult.Stored

        val mine = me.messages.messages(myChat.id).single()
        assertEquals(TIMER_S to now + TIMER_S * 1_000L, mine.expireTimerSeconds to mine.expireAt, "sender row")
        val theirs = checkNotNull(mara.messages.message(stored.messageId))
        assertEquals(TIMER_S to null, theirs.expireTimerSeconds to theirs.expireAt, "author row before it is read")
    }

    private companion object {
        const val TIMER_S = 3_600
        const val HEART = "❤️"
        const val INES = "00000000-0000-4000-8000-0000000000c3"
        const val VECTOR_AUTHOR = "00000000-0000-4000-8000-000000000011"
        const val VECTOR_SENT_AT = 1_767_312_001_000L
    }
}
