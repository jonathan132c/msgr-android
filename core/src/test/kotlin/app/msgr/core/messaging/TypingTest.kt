package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.TypingAction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Typing indicators on a pinned clock (MSGR-3.6-ANDROID AC5; the shared per-conversation map and 15 s clear since
 * MSGR-22.1-ANDROID): nothing here sleeps; time moves by assignment.
 */
class TypingTest {
    private var now = T0
    private val sent = mutableListOf<Pair<String, Content.Typing>>()
    private var indicators = true
    private val prefs =
        object : MessagingPrefs {
            override fun typingIndicators() = indicators
        }
    private val typing = TypingSender(prefs, { now }) { peer, content -> sent += peer to content }
    private val mara = ConversationRow(id = "c1", kind = ConversationKind.Direct, peerAci = PEER, title = "Mara Okafor")

    private fun actions() = sent.map { it.second.action }

    /** Five keystrokes 0.7 s apart: 0, 0.7, 1.4, 2.1 and 2.8 s. */
    private fun typeFiveKeystrokes(conversation: ConversationRow = mara) {
        "hello".indices.forEach { i ->
            now = T0 + i * 700L
            typing.onTextChanged(conversation, "hello".take(i + 1))
        }
    }

    @Test
    fun `five keystrokes within 3 s send exactly one started, and send then one stopped`() {
        typeFiveKeystrokes()
        assertEquals(listOf(TypingAction.Started), actions(), "after five keystrokes")
        assertEquals(PEER, sent.single().first, "started went to ${sent.single().first}")
        assertEquals(T0, sent.single().second.timestamp, "started timestamp")

        now += 300
        typing.onSent(mara)

        assertEquals(listOf(TypingAction.Started, TypingAction.Stopped), actions(), "after send")
    }

    @Test
    fun `started repeats once 10 s have passed while typing continues`() {
        typing.onTextChanged(mara, "h")
        now = T0 + 9_999
        typing.onTextChanged(mara, "he")
        now = T0 + 10_000
        typing.onTextChanged(mara, "hel")

        assertEquals(listOf(TypingAction.Started, TypingAction.Started), actions(), "sent $sent")
    }

    @Test
    fun `emptying the field sends stopped, and stopped is never sent without a started`() {
        typing.onSent(mara)
        typing.onTextChanged(mara, "")
        assertTrue(sent.isEmpty(), "sent without typing: $sent")

        typing.onTextChanged(mara, "h")
        typing.onTextChanged(mara, "")
        typing.onSent(mara)

        assertEquals(listOf(TypingAction.Started, TypingAction.Stopped), actions(), "sent $sent")
    }

    @Test
    fun `with typing_indicators off nothing is sent at all`() {
        indicators = false

        typeFiveKeystrokes()
        typing.onTextChanged(mara, "")
        typing.onSent(mara)

        assertTrue(sent.isEmpty(), "sent with the setting off: $sent")
    }

    @Test
    fun `nothing is sent for a muted, request or blocked conversation`() {
        typeFiveKeystrokes(mara.copy(muted = true))
        typing.onSent(mara.copy(muted = true))
        typeFiveKeystrokes(mara.copy(request = true))
        typing.onSent(mara.copy(request = true))
        typing.onTextChanged(mara, "x", blocked = true)
        typing.onSent(mara, blocked = true)

        assertTrue(sent.isEmpty(), "sent for a muted/request/blocked conversation: $sent")
    }

    /**
     * MSGR-22.1-ANDROID replaced MSGR-3.6's 10 s auto-clear with 15 s (the sender still repeats every 10 s): the entry
     * is still there at 10 s and 14.999 s, and gone at 15 s, with no further signal.
     */
    @Test
    fun `a received started clears itself 15 s later on the clock, and stopped clears it at once`() {
        val state = TypingState { now }
        var changes = 0
        state.onChange = { changes++ }

        state.onReceived(PEER, TypingAction.Started, now)
        assertTrue(state.isTyping(PEER), "not typing right after started")
        now = T0 + 10_000
        assertTrue(state.isTyping(PEER), "not typing 10 s after started (the old window)")
        now = T0 + 14_999
        assertTrue(state.isTyping(PEER), "not typing 14.999 s after started")
        now = T0 + 15_000
        assertFalse(state.isTyping(PEER), "still typing 15 s after started")

        state.onReceived(PEER, TypingAction.Started, now)
        state.onReceived(PEER, TypingAction.Stopped, now)
        assertFalse(state.isTyping(PEER), "still typing after stopped")
        assertEquals(3, changes, "change callbacks: $changes")
    }

    // MSGR-22.1-ANDROID AC2: the three ways an entry clears, each on its own, on a pinned clock.

    @Test
    fun `timer expiry - present at 14,999 ms, cleared at 15,000 ms, with nothing else happening`() {
        val state = TypingState { now }
        state.onReceived(MARA_CHAT, PEER, TypingAction.Started, now)

        now = T0 + TYPING_CLEAR_MS - 1
        assertEquals(listOf(PEER), state.typers(MARA_CHAT), "typers at 14,999 ms")
        assertEquals(1L, state.untilNextExpiry(), "wait left at 14,999 ms")
        now = T0 + TYPING_CLEAR_MS
        assertEquals(emptyList<String>(), state.typers(MARA_CHAT), "typers at 15,000 ms")
        assertEquals(emptyMap<TypingScope, List<String>>(), state.snapshot(), "snapshot at 15,000 ms")
        assertEquals(null, state.untilNextExpiry(), "a wait is still scheduled at 15,000 ms")
    }

    @Test
    fun `an explicit stopped clears the entry at once, the clock unmoved`() {
        val state = TypingState { now }
        state.onReceived(MARA_CHAT, PEER, TypingAction.Started, now)

        state.onReceived(MARA_CHAT, PEER, TypingAction.Stopped, now)

        assertEquals(T0, now, "the clock moved")
        assertEquals(emptyList<String>(), state.typers(MARA_CHAT), "typers after stopped")
    }

    @Test
    fun `a message from that aci in that conversation clears it there, and only there`() {
        val state = TypingState { now }
        var changes = 0
        state.onChange = { changes++ }
        val group = TypingScope.Group(GROUP)
        state.onReceived(MARA_CHAT, PEER, TypingAction.Started, now)
        state.onReceived(group, PEER, TypingAction.Started, now)

        state.clear(MARA_CHAT, PEER)

        assertEquals(emptyList<String>(), state.typers(MARA_CHAT), "1:1 typers after Mara's message")
        assertEquals(listOf(PEER), state.typers(group), "the group entry was cleared by a 1:1 message")
        state.clear(MARA_CHAT, PEER)
        assertEquals(3, changes, "a clear of nothing still reported a change: $changes")
    }

    @Test
    fun `a group lists its typers in the order they started, and a repeat keeps the place`() {
        val state = TypingState { now }
        val group = TypingScope.Group(GROUP)
        state.onReceived(group, INES, TypingAction.Started, now)
        now += 100
        state.onReceived(group, JONAS, TypingAction.Started, now)
        now += 100
        state.onReceived(group, INES, TypingAction.Started, now)

        assertEquals(listOf(INES, JONAS), state.typers(group), "typers order")
        // Ines's repeat restarted her 15 s; Jonas's did not.
        now = T0 + 100 + TYPING_CLEAR_MS
        assertEquals(listOf(INES), state.typers(group), "typers once Jonas ran out")
    }

    @Test
    fun `the sender's cadence stays 10 s while the receiver's clear is 15 s`() {
        assertEquals(10_000L, TYPING_SEND_INTERVAL_MS, "send interval")
        assertEquals(15_000L, TYPING_CLEAR_MS, "clear window")
    }

    @Test
    fun `nothing is sent for Note to Self`() {
        typeFiveKeystrokes(ConversationRow(id = "self", kind = ConversationKind.Self, peerAci = PEER))

        assertTrue(sent.isEmpty(), "sent for Note to Self: $sent")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val PEER = "00000000-0000-4000-8000-0000000000b0"
        const val INES = "00000000-0000-4000-8000-0000000000b1"
        const val JONAS = "00000000-0000-4000-8000-0000000000b2"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        val MARA_CHAT = TypingScope.Direct(PEER)
    }
}
