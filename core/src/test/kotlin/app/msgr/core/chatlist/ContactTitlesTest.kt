package app.msgr.core.chatlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.150-ANDROID: the one row -> title mapping shared by the chat list's group typing copy and
 * rememberContactTitles (the "@" picker, Group info): direct rows only, a row without a peer or a title dropped.
 */
class ContactTitlesTest {
    @Test
    fun `direct rows map their peer aci to their title, every other row is left out`() {
        val rows =
            listOf(
                ConversationRow(id = "d1", kind = ConversationKind.Direct, title = "Mara Okafor", peerAci = MARA),
                ConversationRow(id = "d2", kind = ConversationKind.Direct, title = "Jonas", peerAci = JONAS),
                ConversationRow(id = "g1", kind = ConversationKind.Group, title = "Tenants Union", peerAci = GHOST),
                ConversationRow(id = "s1", kind = ConversationKind.Self, title = "Me", peerAci = SELF),
                ConversationRow(id = "d3", kind = ConversationKind.Direct, title = "No peer", peerAci = null),
                ConversationRow(id = "d4", kind = ConversationKind.Direct, title = null, peerAci = UNTITLED),
            )

        val titles = ContactTitles.of(rows)

        assertEquals(mapOf(MARA to "Mara Okafor", JONAS to "Jonas"), titles, "titles: $titles")
    }

    @Test
    fun `no rows map to no titles, so a group member then reads as Unknown`() {
        val titles = ContactTitles.of(emptyList())

        assertEquals(emptyMap<String, String>(), titles, "titles: $titles")
        val group = ConversationRow(id = "g1", kind = ConversationKind.Group, title = "Tenants Union")
        val label = ChatListTyping.label(group, listOf(MARA), titles::get)
        assertEquals(TypingLabel.One("Unknown"), label, "label: $label")
    }

    private companion object {
        const val MARA = "0a000000-0000-4000-8000-00000000000a"
        const val JONAS = "0b000000-0000-4000-8000-00000000000b"
        const val GHOST = "0c000000-0000-4000-8000-00000000000c"
        const val SELF = "0d000000-0000-4000-8000-00000000000d"
        const val UNTITLED = "0e000000-0000-4000-8000-00000000000e"
    }
}
