package app.msgr.core.stories

import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoryQuotes
import app.msgr.core.stories.StoryReplyFixture.MARA
import app.msgr.core.stories.StoryReplyFixture.ME
import app.msgr.core.stories.StoryReplyFixture.STORY_AT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-23.5-ANDROID review round 1: a reply's quote keeps the story's first line only while the story itself is kept.
 * The story expiry pass that deletes the story nulls the excerpt of every quote of it (kept one millisecond before),
 * and the Stories switch's clear nulls every excerpt; the quote's ids, kind and expiresAt stay, and either way (the
 * clear's even before expiresAt: a scrubbed text quote is unavailable) the bubble reads "Story no longer available".
 */
class StoryQuoteScrubTest {
    private var now = STORY_AT
    private val stories = InMemoryStoryStore()
    private val messages = InMemoryMessageStore()
    private val expiry = StoryExpiry(stories, messages, { now })

    private fun replyQuotingMara(): String {
        val story = StoryReplyFixture.maraStory()
        check(stories.insert(story))
        val chat = messages.directConversation(MARA, now)
        val row =
            MessageRow(
                id = "reply-${messages.messages(chat.id).size}",
                conversationId = chat.id,
                senderAci = ME,
                sentAt = now,
                body = "Save me some!",
                status = MessageStatus.Sent,
                storyQuote = StoryQuotes.of(MARA, STORY_AT, story),
            )
        check(messages.insertMessage(row, incoming = false))
        return row.id
    }

    private fun excerptOf(id: String): String? = checkNotNull(messages.message(id)?.storyQuote).excerpt

    @Test
    fun `the expiry pass that deletes the story nulls its quote's excerpt, not one millisecond before`() {
        val id = replyQuotingMara()
        val expiresAt = StoryReplyFixture.maraStory().expiresAt

        now = expiresAt - 1
        expiry.runOnce()
        assertEquals(StoryReplyFixture.STORY_BODY, excerptOf(id), "excerpt one millisecond before expiry")

        now = expiresAt
        expiry.runOnce()

        assertEquals(null, excerptOf(id), "excerpt once the story expired")
        val quote = checkNotNull(messages.message(id)?.storyQuote)
        assertEquals(STORY_AT to expiresAt, quote.storyTimestamp to quote.expiresAt, "the quote's ids stay")
        assertEquals(false, StoryQuotes.isAvailable(quote, now), "the bubble reads no longer available")
    }

    @Test
    fun `turning Stories off nulls every quote's excerpt whatever its age`() {
        val id = replyQuotingMara()

        expiry.clear()

        assertEquals(null, excerptOf(id), "excerpt after the Stories switch's clear")
        // The story has not reached its expiresAt, so only the scrubbed excerpt can make the bubble read "Story no
        // longer available" instead of a blank "Story · ".
        val quote = checkNotNull(messages.message(id)?.storyQuote)
        assertEquals(false, StoryQuotes.isAvailable(quote, now), "the bubble reads no longer available: $quote")
    }
}
