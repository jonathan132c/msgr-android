package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair

/**
 * MSGR-19.4-ANDROID: the receive-side signal a reaction notification is raised from. A peer's reaction that newly sets
 * or changes its emoji on a message THIS account authored answers [ReceiveResult.ReactionStored] (ids only); every
 * other reaction — to the peer's own message, a replayed identical emoji, a remove, a story reaction, this account's
 * own reaction synced from another of its devices — keeps the answer it had ([ReceiveResult.MessageChanged],
 * [ReceiveResult.Ignored], ...), so nothing else ever looks like one. Real libsignal sessions over [FakeRelay].
 */
class ReactionReceiveSignalTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val ownIdentity = IdentityKeyPair.generate()
    private val self = Party(SELF, relay, clock, identity = ownIdentity)
    private val mara = Party(MARA, relay, clock)

    /** Self sends [body] to Mara (an accepted chat on both sides); returns self's stored outgoing row. */
    private fun selfSends(body: String): MessageRow {
        val chat = self.messages.directConversation(MARA, now)
        mara.messages.directConversation(SELF, now)
        val row = self.outbox.enqueue(chat.id, body)
        self.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        mara.pump()
        self.pump()
        return checkNotNull(self.messages.message(row.id))
    }

    /** Mara sends [body] to self; returns self's stored incoming row. */
    private fun maraSends(body: String): MessageRow {
        self.messages.directConversation(MARA, now)
        val maraChat = mara.messages.directConversation(SELF, now)
        mara.outbox.enqueue(maraChat.id, body)
        mara.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val stored = self.pump().single() as? ReceiveResult.Stored ?: error("self did not store Mara's text")
        mara.pump()
        return checkNotNull(self.messages.message(stored.messageId))
    }

    private fun maraSendsContent(content: Content): ReceiveResult {
        now += 1_000
        assertEquals(SendResult.Sent, mara.sender.send(SELF, content, now), "mara's send of $content")
        return self.pump().single()
    }

    @Test
    fun `a peer's reaction to a message this account sent is ReactionStored with the reactor`() {
        val mine = selfSends("lunch?")

        val result = maraSendsContent(Content.Reaction(mine.sentAt, SELF, THUMBS_UP))

        assertEquals(ReceiveResult.ReactionStored(mine.id, MARA), result, "a reaction to my text")
        val stored = self.messages.reactions(listOf(mine.id))[mine.id]
        assertEquals(listOf(StoredReaction(mine.id, MARA, THUMBS_UP)), stored, "the reaction is applied too")
    }

    @Test
    fun `a changed emoji signals again, a replayed identical one and a remove do not`() {
        val mine = selfSends("lunch?")
        maraSendsContent(Content.Reaction(mine.sentAt, SELF, THUMBS_UP))

        val changed = maraSendsContent(Content.Reaction(mine.sentAt, SELF, HEART))
        val repeated = maraSendsContent(Content.Reaction(mine.sentAt, SELF, HEART))
        val removed = maraSendsContent(Content.Reaction(mine.sentAt, SELF, HEART, remove = true))

        assertEquals(ReceiveResult.ReactionStored(mine.id, MARA), changed, "a changed emoji")
        assertEquals(ReceiveResult.MessageChanged(mine.id), repeated, "the same emoji sent again")
        assertEquals(ReceiveResult.MessageChanged(mine.id), removed, "a remove")
    }

    @Test
    fun `a peer's reaction to the peer's own message stays MessageChanged`() {
        val theirs = maraSends("lunch?")

        val result = maraSendsContent(Content.Reaction(theirs.sentAt, MARA, THUMBS_UP))

        assertEquals(ReceiveResult.MessageChanged(theirs.id), result, "a reaction to a message I did not author")
    }

    @Test
    fun `an edit and a pin of a message this account sent are never ReactionStored`() {
        val mine = selfSends("lunch?")

        val pinned = maraSendsContent(Content.Pin(mine.sentAt, SELF))

        assertEquals(ReceiveResult.MessageChanged(mine.id), pinned, "a pin")
    }

    @Test
    fun `a story reaction never answers ReactionStored`() {
        val mine = selfSends("lunch?")

        val result = maraSendsContent(Content.Reaction(mine.sentAt, SELF, THUMBS_UP, story = true, timestamp = now))

        assertFalse(result is ReceiveResult.ReactionStored, "a story reaction answered $result")
    }

    @Test
    fun `this account's own reaction synced from another of its devices is Ignored`() {
        val tablet = Party(SELF, relay, clock, deviceId = 2, identity = ownIdentity)
        val ownDevices = OwnDevices(DefaultDevicesClient(self.http))
        ownDevices.refresh()
        val syncing =
            MessageSender(
                self.protocol,
                self.http,
                RecordingLogger(),
                selfSync = SelfSync(SELF, 1, ownDevices::deviceIds, ownDevices::generation),
            )
        tablet.messages.directConversation(MARA, now)
        mara.messages.directConversation(SELF, now)

        assertEquals(SendResult.Sent, syncing.send(MARA, Content.Reaction(now, MARA, THUMBS_UP), now), "the send")
        val onTablet = tablet.pump()

        assertEquals(listOf(ReceiveResult.Ignored), onTablet, "the synced own reaction on device 2")
    }

    @Test
    fun `only a peer's set on another author's message reads the previous reaction`() {
        val store = InMemoryMessageStore()
        var reads = 0
        val counting =
            object : MessageStore by store {
                override fun reactions(messageIds: Collection<String>): Map<String, List<StoredReaction>> {
                    reads += 1
                    return store.reactions(messageIds)
                }
            }
        val chat = store.directConversation(MARA, now)
        val mine = MessageRow("m1", chat.id, SELF, sentAt = T0, body = "lunch?", status = MessageStatus.Sent)
        store.insertMessage(mine, incoming = false)
        val mutations = MessageMutations(counting, clock)
        val set = Content.Reaction(T0, SELF, THUMBS_UP)

        mutations.applyReaction(chat.id, MARA, set.copy(remove = true))
        mutations.applyReaction(chat.id, SELF, set)
        mutations.applyReaction(chat.id, MARA, set, detectChange = false)
        assertEquals(0, reads, "reads by a remove, a reaction to the reactor's own message and an own send")

        val peerSet = mutations.applyReaction(chat.id, MARA, set.copy(emoji = HEART))
        assertEquals(1, reads, "reads by a peer's set")
        assertEquals(MutationResult.Reacted(mine.id, SELF), peerSet, "the peer's set")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val MARA = "00000000-0000-4000-8000-00000000000b"
        const val THUMBS_UP = "👍"
        const val HEART = "❤"
    }
}
