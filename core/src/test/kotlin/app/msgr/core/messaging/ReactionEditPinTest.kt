package app.msgr.core.messaging

import app.msgr.core.content.Content
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-5.6-ANDROID AC1-AC3: reactions and edits arrive over real libsignal sessions ([FakeRelay] + [Party]) and are
 * applied by [MessageReceiver] through [MessageMutations]; the edit window and the pin cap are pinned on an injected
 * clock over [InMemoryMessageStore].
 */
class ReactionEditPinTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val self = Party(SELF, relay, clock)
    private val mara = Party(MARA, relay, clock)

    /** Self already talks to Mara (an accepted chat), and Mara sends [body] at the current time; returns self's row. */
    private fun maraSends(body: String): MessageRow {
        val selfChat = self.messages.directConversation(MARA, now)
        val maraChat = mara.messages.directConversation(SELF, now)
        mara.outbox.enqueue(maraChat.id, body)
        mara.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val got = self.pump()
        val stored = got.single() as? ReceiveResult.Stored ?: error("self processed Mara's text as $got")
        mara.pump()
        return checkNotNull(self.messages.message(stored.messageId)).also { check(it.conversationId == selfChat.id) }
    }

    /** Mara sends [content] straight through her sender, and self processes it. */
    private fun maraSendsContent(content: Content): ReceiveResult {
        assertEquals(SendResult.Sent, mara.sender.send(SELF, content, now), "mara's send of $content")
        return self.pump().single()
    }

    private fun reactionsOn(row: MessageRow): List<StoredReaction> {
        val byMessage = self.messages.reactions(listOf(row.id))
        return byMessage[row.id].orEmpty()
    }

    @Test
    fun `a reaction is stored once per author, replaced by the next one and deleted by remove`() {
        val message = maraSends("lunch?")

        val first = maraSendsContent(Content.Reaction(message.sentAt, MARA, THUMBS_UP))
        val afterFirst = reactionsOn(message)
        val second = maraSendsContent(Content.Reaction(message.sentAt, MARA, HEART))
        val afterSecond = reactionsOn(message)
        val removed = maraSendsContent(Content.Reaction(message.sentAt, MARA, HEART, remove = true))

        assertEquals(ReceiveResult.MessageChanged(message.id), first, "first reaction")
        assertEquals(listOf(StoredReaction(message.id, MARA, THUMBS_UP)), afterFirst, "rows after the first reaction")
        assertEquals(ReceiveResult.MessageChanged(message.id), second, "second reaction")
        assertEquals(listOf(StoredReaction(message.id, MARA, HEART)), afterSecond, "rows after the replacing reaction")
        assertEquals(ReceiveResult.MessageChanged(message.id), removed, "remove")
        assertTrue(reactionsOn(message).isEmpty(), "rows after remove: ${reactionsOn(message)}")
    }

    @Test
    fun `a reaction to a message that does not exist changes nothing and is not queued for its arrival`() {
        val message = maraSends("lunch?")
        maraSendsContent(Content.Reaction(message.sentAt, MARA, THUMBS_UP))
        val conversation = message.conversationId
        val rowsBefore = self.messages.messages(conversation)
        val missingAt = T0 + 60_000

        val dropped = maraSendsContent(Content.Reaction(missingAt, MARA, HEART))
        now = missingAt
        val late = maraSends("the target, arriving after its reaction")

        assertEquals(ReceiveResult.Dropped, dropped, "a reaction to an unknown target")
        assertEquals(listOf(StoredReaction(message.id, MARA, THUMBS_UP)), reactionsOn(message), "existing reactions")
        assertEquals(rowsBefore.size + 1, self.messages.messages(conversation).size, "rows besides the late target")
        assertEquals(missingAt, late.sentAt, "the late message is the one the reaction named")
        assertTrue(reactionsOn(late).isEmpty(), "the dropped reaction was applied later: ${reactionsOn(late)}")
        assertTrue(self.logger.lines.any { "mutation_target_unknown" in it }, "drop not logged: ${self.logger.lines}")
        self.logger.lines.forEach { assertFalse(HEART in it || THUMBS_UP in it, "a log line carries an emoji: $it") }
    }

    @Test
    fun `an edit from the author 23 h after sent_at replaces the body and keeps the old one`() {
        val message = maraSends("Meet at 5")
        now = message.sentAt + 23 * HOUR

        val result = maraSendsContent(Content.Edit(message.sentAt, "Meet at 6"))

        val row = checkNotNull(self.messages.message(message.id))
        assertEquals(ReceiveResult.MessageChanged(message.id), result, "the edit")
        assertEquals("Meet at 6", row.body, "body after the edit")
        assertEquals(now, row.editedAt, "edited_at")
        assertEquals(listOf("Meet at 5"), self.messages.edits(message.id).map { it.body }, "message_edits")
    }

    @Test
    fun `an edit 25 h after sent_at changes nothing and is logged as an event only`() {
        val message = maraSends("Meet at 5")
        now = message.sentAt + 25 * HOUR

        val result = maraSendsContent(Content.Edit(message.sentAt, "Meet at 6"))

        assertEquals(ReceiveResult.Dropped, result, "a late edit")
        assertEquals(message, self.messages.message(message.id), "the row after a late edit")
        assertTrue(self.messages.edits(message.id).isEmpty(), "message_edits after a late edit")
        assertTrue(self.logger.lines.any { "edit_rejected_window" in it }, "not logged: ${self.logger.lines}")
        self.logger.lines.forEach { assertFalse("Meet" in it, "a log line carries a body: $it") }
    }

    @Test
    fun `the same edit from a different aci changes nothing, on the wire and at the rule`() {
        val message = maraSends("Meet at 5")
        now = message.sentAt + 23 * HOUR
        val stranger = Party(OTHER, relay, clock)
        self.messages.directConversation(OTHER, now)

        assertEquals(SendResult.Sent, stranger.sender.send(SELF, Content.Edit(message.sentAt, "hijacked"), now), "send")
        val wire = self.pump().single()
        val rule = MessageMutations(self.messages, clock).applyEdit(message, OTHER, "hijacked")

        assertEquals(ReceiveResult.Dropped, wire, "an edit from another aci over the wire")
        assertEquals(MutationResult.Dropped(DropReason.NotAuthor), rule, "an edit of Mara's row by another aci")
        assertEquals(message, self.messages.message(message.id), "the row after foreign edits")
        assertTrue(self.messages.edits(message.id).isEmpty(), "message_edits after foreign edits")
    }

    @Test
    fun `the edit rule on a pinned clock - author within 24 h only, text only`() {
        val store = InMemoryMessageStore()
        val conversation = store.directConversation(MARA, T0)
        val text = MessageRow("m1", conversation.id, MARA, T0, body = "old", status = MessageStatus.Delivered)
        store.insertMessage(text, incoming = true)

        assertNull(MessageMutations.checkEdit(text, MARA, T0 + 24 * HOUR), "exactly 24 h is inside the window")
        val late = MessageMutations.checkEdit(text, MARA, T0 + 24 * HOUR + 1)
        assertEquals(DropReason.EditWindowClosed, late, "24 h + 1 ms")
        assertEquals(DropReason.NotAuthor, MessageMutations.checkEdit(text, OTHER, T0 + 1), "another author")
        val voice = text.copy(id = "m2", kind = MessageKind.Voice)
        assertEquals(DropReason.NotEditable, MessageMutations.checkEdit(voice, MARA, T0 + 1), "a voice note")
    }

    @Test
    fun `pinning a fourth message unpins the oldest and the banner cycles 1 of 3 to 2 of 3`() {
        val store = InMemoryMessageStore()
        val conversation = store.directConversation(MARA, T0)
        val rows =
            (1..4).map { n ->
                MessageRow("m$n", conversation.id, MARA, T0 + n, body = "pin $n", status = MessageStatus.Delivered)
                    .also { store.insertMessage(it, incoming = true) }
            }
        val pins = Pins(store, clock)

        rows.take(3).forEach { row ->
            now += 1_000
            assertEquals(MutationResult.Applied(row.id), pins.pin(row), "pinning ${row.id}")
        }
        now += 1_000
        pins.apply(conversation.id, Content.Pin(rows[3].sentAt, MARA))

        val left = store.pins(conversation.id).map { it.messageId }
        assertEquals(listOf("m2", "m3", "m4"), left, "pins after the fourth")
        val banner = checkNotNull(PinnedBannerModel.of(store.pins(conversation.id), store::message))
        assertEquals(1 to 3, banner.position to banner.count, "banner $banner")
        assertEquals("Pinned: pin 4 · 1 of 3", banner.text, "banner text")
        val next = banner.next()
        assertEquals(2 to 3, next.position to next.count, "banner after next() $next")
        assertEquals("m3", next.current.messageId, "the message next() scrolls to")
        assertEquals(1, next.next().next().position, "next() wraps from 3 of 3 back to 1")
    }

    @Test
    fun `a received pin and unpin apply in the sender's conversation, and one for an unknown target is dropped`() {
        val message = maraSends("pin me")

        val pinned = maraSendsContent(Content.Pin(message.sentAt, MARA))
        val afterPin = self.messages.pins(message.conversationId).map { it.messageId }
        val unpinned = maraSendsContent(Content.Pin(message.sentAt, MARA, unpin = true))
        val unknown = maraSendsContent(Content.Pin(message.sentAt + 1, MARA))

        assertEquals(ReceiveResult.MessageChanged(message.id), pinned, "pin")
        assertEquals(listOf(message.id), afterPin, "pins after the pin")
        assertEquals(ReceiveResult.MessageChanged(message.id), unpinned, "unpin")
        assertEquals(ReceiveResult.Dropped, unknown, "a pin of an unknown target")
        assertTrue(self.messages.pins(message.conversationId).isEmpty(), "pins at the end")
    }

    @Test
    fun `the send side runs the same rules - an edit past 24 h is refused and never sent`() {
        val chat = self.messages.directConversation(MARA, now)
        mara.messages.directConversation(SELF, now)
        val mine = self.outbox.enqueue(chat.id, "typo")
        self.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        mara.pump()
        self.pump()
        val actions = MessageActions(self.messages, self.sender, SELF, clock)
        val putsBefore = relay.putsFrom(SELF, MARA).size

        now = mine.sentAt + 25 * HOUR
        val late = actions.edit(mine, "fixed")
        now = mine.sentAt + HOUR
        val inTime = actions.edit(mine, "fixed")
        val reacted = actions.react(checkNotNull(self.messages.message(mine.id)), THUMBS_UP)

        assertEquals(MessageActionResult.Refused(DropReason.EditWindowClosed), late, "a late edit of my own message")
        assertEquals(MessageActionResult.Done(sent = true), inTime, "an edit inside the window")
        assertEquals(MessageActionResult.Done(sent = true), reacted, "a reaction")
        assertEquals(putsBefore + 2, relay.putsFrom(SELF, MARA).size, "PUTs: the late edit must not be one")
        val maraGot = mara.pump()
        val maraRow = mara.messages.messages(mara.messages.directConversation(SELF, now).id).single()
        assertEquals(2, maraGot.count { it is ReceiveResult.MessageChanged }, "mara applied $maraGot")
        assertEquals("fixed", maraRow.body, "mara's copy after the edit")
        val maraReactions = mara.messages.reactions(listOf(maraRow.id))[maraRow.id]
        assertEquals(listOf(StoredReaction(maraRow.id, SELF, THUMBS_UP)), maraReactions, "mara's reactions")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val HOUR = 3_600_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val MARA = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
        const val THUMBS_UP = "👍"
        const val HEART = "❤"
    }
}
