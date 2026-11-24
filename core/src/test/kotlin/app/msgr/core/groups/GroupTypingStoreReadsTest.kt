package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.TypingScope
import app.msgr.core.messaging.TypingSender
import app.msgr.core.messaging.TypingState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-11.150-ANDROID: a typing document inside a group's own envelope reads the group record from the store ONCE —
 * GroupReceiver.onGroupEnvelope already loaded and validated it (memberRecord), so the typing path must not read it
 * again. Pre-fix this counted 2 reads (onEnvelopeTyping -> onGroupTyping re-read the record); post-fix 1. The result
 * and the group entry are unchanged.
 */
class GroupTypingStoreReadsTest {
    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val outcomes = mutableListOf<GroupOutcome>()

    /** Delegates every call to [inner], counting [group] reads per id. */
    private class CountingGroupStore(
        private val inner: GroupStore,
    ) : GroupStore by inner {
        val reads = mutableMapOf<String, Int>()

        override fun group(id: String): GroupRecord? {
            reads[id] = (reads[id] ?: 0) + 1
            return inner.group(id)
        }
    }

    @Test
    fun `one in-group typing envelope reads the group record once and still updates the group's entry`() {
        val created = a.manager.create(NAME, "", listOf(B))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        b.pump()
        val groupId = (created as GroupOutcome.Created).groupId
        val prefs =
            object : MessagingPrefs {
                override fun typingIndicators() = true
            }
        val sendGroup = { id: String, content: Content.Typing -> outcomes += a.sender.send(id, content, now) }
        val composer = TypingSender(prefs, clock, sendGroup = sendGroup) { _, _ -> error("a group keystroke went 1:1") }
        composer.onTextChanged(ConversationRow(id = groupId, kind = ConversationKind.Group, title = NAME), "h")
        assertEquals(listOf<GroupOutcome>(GroupOutcome.Done), outcomes, "A's group typing send")
        assertTrue(server.batches(groupId).isNotEmpty(), "no group batch was sent")

        val counting = CountingGroupStore(b.groups)
        val typing = TypingState(clock)
        val receiver =
            GroupReceiver(b.party.protocol, counting, b.party.messages, b.manager, b.client, B, clock, null, typing)
        val envelope = relay.drain(B, 1).single { it.groupId != null }

        val result = receiver.onGroupEnvelope(envelope)

        assertEquals(ReceiveResult.TypingUpdated, result, "B's handling of the in-group typing envelope")
        assertEquals(1, counting.reads[groupId], "store.group($groupId) reads on the typing path: ${counting.reads}")
        assertEquals(listOf(A), typing.typers(TypingScope.Group(groupId)), "B's group entry")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val NAME = "Tenants Union"
    }
}
