package app.msgr.android.ui.stories

import app.msgr.android.ui.conversation.StoryReplyCopy
import app.msgr.android.ui.conversation.storyQuoteText
import app.msgr.android.ui.conversation.storyReactionText
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoryQuotes
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryOwner
import app.msgr.core.stories.StoryRules
import app.msgr.core.stories.StoryViewer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StoryConversationTest {
    private val rows = listOf(
        ConversationRow(id = "direct-id", peerAci = "mara", title = "Mara"),
        ConversationRow(id = "group-id", kind = ConversationKind.Group, title = "Tenants Union"),
    )

    @Test
    fun `person row keys resolve by peer ACI and group row keys resolve by group ID`() {
        assertEquals("direct-id", storyConversationId(StoryOwner.Person("mara"), rows), "direct conversation ID")
        assertEquals("group-id", storyConversationId(StoryOwner.Group("group-id"), rows), "group conversation ID")
        assertEquals(null, storyConversationId(StoryOwner.Person("direct-id"), rows), "ID mistaken for peer ACI")
    }

    /** MSGR-23.5-ANDROID AC1: the sender's quote of Mara's text story is "Story · <its first line>". */
    @Test
    fun `the sender's quote of a text story reads Story then the story's first line`() {
        val story = textStory("First tomatoes of the year. Bring a bag Saturday.\nPlot 14")
        val quote = StoryQuotes.of(MARA, AT, story)

        assertEquals("Story · First tomatoes of the year. Bring a bag Saturday.", storyQuoteText(quote, ME, AT, COPY))
    }

    /** MSGR-23.5-ANDROID AC5: the author's copy reads "Your story · …"; a photo or video story names its kind. */
    @Test
    fun `the author's quote reads Your story, and media stories read Photo or Video`() {
        val own = StoryQuotes.of(ME, AT, textStory("Rally at noon", author = ME))
        val photo = StoryQuotes.of(MARA, AT, mediaStory("image/jpeg"))
        val video = StoryQuotes.of(MARA, AT, mediaStory("video/mp4"))

        assertEquals("Your story · Rally at noon", storyQuoteText(own, ME, AT, COPY), "own text story")
        assertEquals("Story · Photo", storyQuoteText(photo, ME, AT, COPY), "photo story")
        assertEquals("Story · Video", storyQuoteText(video, ME, AT, COPY), "video story")
    }

    /**
     * MSGR-23.5-ANDROID AC5: "Story no longer available" exactly AT the story's expiry on the injected clock (one
     * millisecond earlier it still shows), and for a story this device did not hold when the row was written.
     */
    @Test
    fun `the quote becomes Story no longer available at the story's expiry, and for a story never held`() {
        val quote = StoryQuotes.of(ME, AT, textStory("Rally at noon", author = ME))
        val expiresAt = AT + StoryRules.LIFETIME_MS

        assertEquals("Your story · Rally at noon", storyQuoteText(quote, ME, expiresAt - 1, COPY), "1 ms before")
        assertEquals(UNAVAILABLE, storyQuoteText(quote, ME, expiresAt, COPY), "at expiry")
        assertEquals(UNAVAILABLE, storyQuoteText(quote, ME, expiresAt + 60_000, COPY), "after expiry")
        val gone = StoryQuotes.of(ME, AT, story = null)
        assertEquals(UNAVAILABLE, storyQuoteText(gone, ME, AT, COPY), "story deleted before the reply was stored")
    }

    /** MSGR-23.5-ANDROID AC2/AC5: both sides of a story reaction row. */
    @Test
    fun `a story reaction row reads You reacted on the sender and Name reacted on the author`() {
        val sent = reaction(senderAci = ME)
        val received = reaction(senderAci = MARA)

        assertEquals("You reacted ❤️ to Mara Okafor's story", storyReactionText(sent, ME, "Mara Okafor", COPY))
        assertEquals("Mara Okafor reacted ❤️ to your story", storyReactionText(received, ME, "Mara Okafor", COPY))
    }

    /** MSGR-23.5-ANDROID AC6: the reply field addresses the author by first name — for a group story too. */
    @Test
    fun `the reply placeholder's name is the author's first name, from the group story's direct conversation too`() {
        val direct = textStory("x")
        val group = textStory("x").copy(groupId = "group-id")
        val people = listOf(ConversationRow(id = "c", peerAci = MARA, title = "Mara Okafor"))

        assertEquals("Mara", storyAuthorFirstName(selection(direct, MARA, "Mara Okafor"), people), "person row")
        assertEquals("Mara", storyAuthorFirstName(selection(group, "group-id", "Tenants Union"), people), "group row")
        assertEquals("Unknown", storyAuthorFirstName(selection(group, "group-id", "Tenants Union"), emptyList()))
    }

    private fun selection(
        story: StoredStory,
        rowId: String,
        title: String,
    ) = checkNotNull(
        StoryViewer(StoryFormat.sections(listOf(story), AT, { title }, { title }), listOf(story), rowId, AT).selection,
    )

    private fun textStory(
        body: String,
        author: String = MARA,
    ) = StoredStory(author, AT, text = StoryText(body, "#3E6B14", StoryFont.Display), receivedAt = AT)

    private fun mediaStory(contentType: String) = StoredStory(
        MARA,
        AT,
        attachment = AttachmentPointer("a1", ByteArray(32), ByteArray(12), ByteArray(32), 10, contentType),
        receivedAt = AT,
    )

    private fun reaction(senderAci: String) = MessageRow(
        id = "r-$senderAci",
        conversationId = "c",
        senderAci = senderAci,
        sentAt = AT,
        body = "❤️",
        kind = MessageKind.StoryReaction,
    )

    private companion object {
        const val ME = "00000000-0000-4000-8000-0000000000a1"
        const val MARA = "00000000-0000-4000-8000-0000000000b2"
        const val AT = 1_767_303_000_000L
        const val UNAVAILABLE = "Story no longer available"

        /** The English string resources, as the composables read them. */
        val COPY =
            StoryReplyCopy(
                theirs = "Story · %1\$s",
                yours = "Your story · %1\$s",
                photo = "Photo",
                video = "Video",
                unavailable = UNAVAILABLE,
                reactedByYou = "You reacted %1\$s to %2\$s's story",
                reactedByPeer = "%1\$s reacted %2\$s to your story",
            )
    }
}
