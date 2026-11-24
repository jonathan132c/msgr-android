package app.msgr.core.chatlist

import app.msgr.core.content.TypingAction
import app.msgr.core.messaging.TypingScope
import app.msgr.core.messaging.TypingState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The chat list's typing copy and gate (MSGR-22.1-ANDROID AC3/AC5, unit half): which form a row's typing takes, whom
 * a group names in which order, and which rows may show typing at all even while their entry is non-empty.
 */
class TypingLabelTest {
    private val titles = mapOf(MARA to "Mara Okafor", INES to "Ines Duarte", JONAS to "Jonas Reyes", AMA to "Ama")
    private val mara =
        ConversationRow(id = "c-mara", kind = ConversationKind.Direct, peerAci = MARA, title = "Mara Okafor")
    private val union = ConversationRow(id = GROUP, kind = ConversationKind.Group, title = "Tenants Union")

    private fun label(
        row: ConversationRow,
        vararg typers: String,
    ) = ChatListTyping.label(row, typers.toList(), titles::get)

    @Test
    fun `a direct conversation reads typing, whoever is in its entry`() {
        assertEquals(TypingLabel.Direct, label(mara, MARA), "direct label")
        assertNull(label(mara), "label with nobody typing")
    }

    @Test
    fun `a group names one, then two members by first name in start order, then counts three or more`() {
        assertEquals(TypingLabel.One("Ines"), label(union, INES), "one typer")
        assertEquals(TypingLabel.Two("Ines", "Jonas"), label(union, INES, JONAS), "two typers")
        assertEquals(TypingLabel.Two("Jonas", "Ines"), label(union, JONAS, INES), "two typers, Jonas first")
        assertEquals(TypingLabel.Many(3), label(union, INES, JONAS, AMA), "three typers")
        assertEquals(TypingLabel.Many(4), label(union, INES, JONAS, AMA, MARA), "four typers")
    }

    @Test
    fun `a single-word title is the whole name and an unknown member reads Unknown, never an aci`() {
        assertEquals(TypingLabel.One("Ama"), label(union, AMA), "single-word title")
        assertEquals(TypingLabel.One("Unknown"), label(union, STRANGER), "member with no title")
    }

    @Test
    fun `the gate - indicators off, blocked, muted and request rows never show typing`() {
        assertTrue(ChatListTyping.shows(mara, indicatorsOn = true), "a plain row")
        assertFalse(ChatListTyping.shows(mara, indicatorsOn = false), "typing_indicators off")
        assertFalse(ChatListTyping.shows(mara.copy(blocked = true), indicatorsOn = true), "blocked")
        assertFalse(ChatListTyping.shows(mara.copy(muted = true), indicatorsOn = true), "muted")
        assertFalse(ChatListTyping.shows(mara.copy(request = true), indicatorsOn = true), "request")
    }

    @Test
    fun `labels gate per row at render while every entry stays non-empty, and leave the other rows alone`() {
        val state = TypingState { T0 }
        state.onReceived(TypingScope.Direct(MARA), MARA, TypingAction.Started)
        state.onReceived(TypingScope.Group(GROUP), INES, TypingAction.Started)
        state.onReceived(TypingScope.Direct(JONAS), JONAS, TypingAction.Started)
        val jonas = ConversationRow(id = "c-jonas", kind = ConversationKind.Direct, peerAci = JONAS, muted = true)
        val dad = ConversationRow(id = "c-dad", kind = ConversationKind.Direct, peerAci = DAD)
        val rows = listOf(mara, union, jonas, dad)

        val on = ChatListTyping.labels(rows, state.snapshot(), indicatorsOn = true, titles::get)
        val off = ChatListTyping.labels(rows, state.snapshot(), indicatorsOn = false, titles::get)

        assertEquals(mapOf("c-mara" to TypingLabel.Direct, GROUP to TypingLabel.One("Ines")), on, "labels, setting on")
        assertEquals(emptyMap<String, TypingLabel>(), off, "labels, setting off")
        assertEquals(3, state.snapshot().size, "the gate emptied an entry: ${state.snapshot()}")
        val blocked = ChatListTyping.labels(listOf(mara.copy(blocked = true)), state.snapshot(), true, titles::get)
        val request = ChatListTyping.labels(listOf(mara.copy(request = true)), state.snapshot(), true, titles::get)
        assertEquals(emptyMap<String, TypingLabel>(), blocked + request, "blocked / request labels")
    }

    @Test
    fun `Note to Self never shows typing`() {
        val self = ConversationRow(id = "self", kind = ConversationKind.Self, peerAci = MARA)
        val snapshot = mapOf<TypingScope, List<String>>(TypingScope.Direct(MARA) to listOf(MARA))

        val labels = ChatListTyping.labels(listOf(self), snapshot, indicatorsOn = true, titles::get)

        assertEquals(emptyMap<String, TypingLabel>(), labels, "Note to Self labels")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val MARA = "00000000-0000-4000-8000-0000000000b0"
        const val INES = "00000000-0000-4000-8000-0000000000b1"
        const val JONAS = "00000000-0000-4000-8000-0000000000b2"
        const val AMA = "00000000-0000-4000-8000-0000000000b3"
        const val DAD = "00000000-0000-4000-8000-0000000000b4"
        const val STRANGER = "00000000-0000-4000-8000-0000000000b5"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
    }
}
