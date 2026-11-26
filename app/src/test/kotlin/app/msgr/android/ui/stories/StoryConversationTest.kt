package app.msgr.android.ui.stories

import android.content.Context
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
import app.msgr.core.stories.StoryIdentity
import app.msgr.core.stories.StoryOwner
import app.msgr.core.stories.StoryRules
import app.msgr.core.stories.StoryViewer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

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

    /**
     * MSGR-23.5-ANDROID review: the Stories switch's clear scrubs a text quote's excerpt before its expiresAt, and the
     * bubble then reads "Story no longer available", never a blank "Story · "; a media quote never had an excerpt.
     */
    @Test
    fun `a text quote whose excerpt was scrubbed before its expiry reads Story no longer available`() {
        val scrubbed = StoryQuotes.of(MARA, AT, textStory("Rally at noon")).copy(excerpt = null)
        val photo = StoryQuotes.of(MARA, AT, mediaStory("image/jpeg"))

        assertEquals(UNAVAILABLE, storyQuoteText(scrubbed, ME, AT, COPY), "scrubbed text quote before expiry")
        assertEquals("Story · Photo", storyQuoteText(photo, ME, AT, COPY), "photo quote, no excerpt")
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
        // Review round 1: a fellow member never messaged 1:1 is named by the author's contact title.
        val member = storyAuthorFirstName(selection(group, "group-id", "Tenants Union"), emptyList(), "Mara Okafor")
        assertEquals("Mara", member, "group author with no direct conversation")
    }

    /**
     * MSGR-11.187-ANDROID nit 1: a person's story names its author from its own row, so moving to it reads no
     * conversation at all; only a group story's author needs the conversations table, read once.
     */
    @Test
    fun `a person story reads no conversation rows and a group story reads them once`() = runBlocking {
        var reads = 0
        val people = listOf(ConversationRow(id = "c", peerAci = MARA, title = "Mara Okafor"))
        val countingRows: suspend () -> List<ConversationRow> = {
            reads++
            people
        }
        val person = selection(textStory("x"), MARA, "Mara Okafor")
        val group = selection(textStory("x").copy(groupId = "group-id"), "group-id", "Tenants Union")

        assertEquals("Mara", storyReplyAuthorName(person, countingRows, { null }, CATCHING), "person story's name")
        assertEquals(0, reads, "conversation reads for a person's story")
        assertEquals("Mara", storyReplyAuthorName(group, countingRows, { null }, CATCHING), "group story's name")
        assertEquals(1, reads, "conversation reads after a group story")
    }

    /**
     * MSGR-11.187-ANDROID nit 4: a group story whose name read fails falls back to ITS OWN placeholder, never to
     * whatever the field showed for the previous story (the old `?: value`).
     */
    @Test
    fun `a failed group lookup falls back to this story's placeholder, not the previous name`() = runBlocking {
        val group = selection(textStory("x").copy(groupId = "group-id"), "group-id", "Tenants Union")
        val failing: suspend () -> List<ConversationRow> = { error("msgr.db closed") }

        val name = storyReplyAuthorName(group, failing, { "Mara Okafor" }, CATCHING)

        assertEquals(storyAuthorFirstName(group, emptyList()), name, "name after a failed read")
    }

    /** Review round 1: one reply and one reaction in flight at a time, so repeated taps send nothing twice. */
    @Test
    fun `repeated Send and React taps while one is in flight send once each`() {
        val gate = CompletableDeferred<Unit>()
        val sends = GatedSends(gate)
        val state = StoryReplyBarState()
        // Unconfined: each launch runs to the gate at once, and resumes inside gate.complete — no timing involved.
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val actions = state.actions(scope, mock(Context::class.java), sends) { StoryIdentity(MARA, 1L) }
        actions.onDraft("Save me some")

        repeat(3) {
            actions.onSend()
            actions.onReact("❤️")
        }
        assertEquals(1 to 1, sends.replies to sends.reacts, "sends while the first ones are in flight")

        gate.complete(Unit)
        assertEquals("", state.draft, "the draft cleared once queued")
        actions.onReact("❤️")
        assertEquals(2, sends.reacts, "a react after the first finished")
        scope.cancel()
    }

    /**
     * Review round 2: a draft typed for one story never goes to the next story's author — Send after the viewer moved
     * on sends nothing, and the route's [StoryReplyBarState.showing] empties the field for the new story.
     */
    @Test
    fun `a draft typed on story one is not sent to story two's author and clears when story two shows`() {
        val sends = RecordingSends()
        val state = StoryReplyBarState()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        var current = StoryIdentity(MARA, 1L)
        val actions = state.actions(scope, mock(Context::class.java), sends) { current }
        actions.onDraft("For Mara only")

        current = StoryIdentity(ME, 2L)
        actions.onSend()
        assertEquals(emptyList<Pair<StoryIdentity, String>>(), sends.replies, "replies after moving to story two")

        state.showing(current)
        assertEquals("", state.draft, "draft once story two shows")
        actions.onDraft("For story two")
        actions.onSend()
        assertEquals(listOf(current to "For story two"), sends.replies, "a draft typed on story two")
        scope.cancel()
    }

    private class RecordingSends : StoryReplySends {
        val replies = mutableListOf<Pair<StoryIdentity, String>>()

        override suspend fun reply(
            context: Context,
            story: StoryIdentity,
            body: String,
        ): Boolean = replies.add(story to body)

        override suspend fun react(
            context: Context,
            story: StoryIdentity,
            emoji: String,
        ): Boolean = true
    }

    private class GatedSends(
        private val gate: CompletableDeferred<Unit>,
    ) : StoryReplySends {
        var replies = 0
        var reacts = 0

        override suspend fun reply(
            context: Context,
            story: StoryIdentity,
            body: String,
        ): Boolean {
            replies++
            gate.await()
            return true
        }

        override suspend fun react(
            context: Context,
            story: StoryIdentity,
            emoji: String,
        ): Boolean {
            reacts++
            gate.await()
            return true
        }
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

        /** Messaging.guarded's contract without its logger: a failure is null. */
        val CATCHING: suspend (suspend () -> String) -> String? = { block -> runCatching { block() }.getOrNull() }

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
