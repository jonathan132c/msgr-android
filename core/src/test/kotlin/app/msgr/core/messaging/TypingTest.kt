package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.TypingAction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Typing indicators on a pinned clock (MSGR-3.6-ANDROID AC5): nothing here sleeps; time moves by assignment. */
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

    @Test
    fun `a received started clears itself 10 s later on the clock, and stopped clears it at once`() {
        val state = TypingState { now }
        var changes = 0
        state.onChange = { changes++ }

        state.onReceived(PEER, TypingAction.Started, now)
        assertTrue(state.isTyping(PEER), "not typing right after started")
        now = T0 + 9_999
        assertTrue(state.isTyping(PEER), "not typing 9.999 s after started")
        now = T0 + 10_000
        assertFalse(state.isTyping(PEER), "still typing 10 s after started")

        state.onReceived(PEER, TypingAction.Started, now)
        state.onReceived(PEER, TypingAction.Stopped, now)
        assertFalse(state.isTyping(PEER), "still typing after stopped")
        assertEquals(3, changes, "change callbacks: $changes")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val PEER = "00000000-0000-4000-8000-0000000000b0"
    }
}
