package app.msgr.core.groups

import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** MSGR-6.2-ANDROID: the Mentions and Search chips' on-device filters, and the composer's "@" completion. */
class GroupMessageFiltersTest {
    private fun row(
        id: String,
        sender: String,
        body: String?,
        kind: MessageKind = MessageKind.Text,
    ) = MessageRow(
        id = id,
        conversationId = "g",
        senderAci = sender,
        sentAt = id.length.toLong(),
        body = body,
        kind = kind,
    )

    private val rows =
        listOf(
            row("a", OTHER, "@Rowan can you bring the minutes?"),
            row("b", OTHER, "Meeting at 6"),
            row("c", SELF, "@Rowan note to self"),
            row("d", OTHER, "@rowan lowercase works too"),
            row("e", OTHER, null, MessageKind.Unsupported),
            row("f", OTHER, "email rowan@example.com is not a mention of @Rowa"),
        )

    @Test
    fun `mentions are others' texts naming this account's profile name, case-insensitively`() {
        val found = GroupMessageFilters.mentioning(rows, SELF, listOf("Rowan", " "))

        assertEquals(listOf("a", "d"), found.map { it.id }, "mentions")
        assertEquals(emptyList<MessageRow>(), GroupMessageFilters.mentioning(rows, SELF, emptyList()), "no names")
    }

    @Test
    fun `search matches text bodies only, and a blank query matches nothing`() {
        assertEquals(listOf("b"), GroupMessageFilters.search(rows, " meeting ").map { it.id }, "search")
        assertEquals(emptyList<MessageRow>(), GroupMessageFilters.search(rows, "  "), "blank")
    }

    @Test
    fun `the at-query at the end of the composer is found and completed with the picked name`() {
        assertEquals("In", GroupMessageFilters.mentionQuery("hi @In"), "query")
        assertEquals("", GroupMessageFilters.mentionQuery("@"), "a bare @")
        assertNull(GroupMessageFilters.mentionQuery("mail me@host"), "an address is no mention")
        assertNull(GroupMessageFilters.mentionQuery("@Ines done"), "a finished mention")
        assertEquals("hi @Ines Vidal ", GroupMessageFilters.completeMention("hi @In", "Ines Vidal"), "completion")
        assertEquals("@Ines ", GroupMessageFilters.completeMention("@", "Ines"), "from a bare @")
        assertEquals("no mention", GroupMessageFilters.completeMention("no mention", "Ines"), "nothing to complete")
    }

    private companion object {
        const val SELF = "0a000000-0000-4000-8000-00000000000a"
        const val OTHER = "0b000000-0000-4000-8000-00000000000b"
    }
}
