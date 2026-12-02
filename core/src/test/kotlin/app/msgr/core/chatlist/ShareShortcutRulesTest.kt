package app.msgr.core.chatlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-28.2-ANDROID: the published direct-share set and the tap-time eligibility re-check. */
class ShareShortcutRulesTest {
    private val mara = ConversationRow(id = "mara", title = "Mara Okafor", lastMessageAt = 300)
    private val family =
        ConversationRow(id = "family", kind = ConversationKind.Group, title = "Family", lastMessageAt = 200)
    private val jonas = ConversationRow(id = "jonas", title = "Jonas", lastMessageAt = 100)

    @Test
    fun `recently messaged chats are published most recent first`() {
        val published = ShareShortcutRules.published(listOf(jonas, mara, family), max = 8).map { it.id }

        assertEquals(listOf("mara", "family", "jonas"), published, "published order")
    }

    @Test
    fun `blocked chats, requests, Note to Self, unnamed and never-messaged chats are not published`() {
        val rows =
            listOf(
                mara,
                ConversationRow(id = "blocked", title = "Blocked", lastMessageAt = 900, blocked = true),
                ConversationRow(id = "request", title = "Stranger", lastMessageAt = 800, request = true),
                ConversationRow(id = "self", kind = ConversationKind.Self, lastMessageAt = 700),
                ConversationRow(id = "unnamed", title = " ", lastMessageAt = 600),
                ConversationRow(id = "quiet", title = "Never messaged"),
            )

        val published = ShareShortcutRules.published(rows, max = 8).map { it.id }

        assertEquals(listOf("mara"), published, "published")
    }

    @Test
    fun `the published set is capped and ties keep a stable order`() {
        val tie = ConversationRow(id = "a-tie", title = "Tie", lastMessageAt = 300)

        assertEquals(listOf("a-tie", "mara"), ShareShortcutRules.published(listOf(mara, tie, jonas), 2).map { it.id })
        assertEquals(emptyList<String>(), ShareShortcutRules.published(listOf(mara), 0).map { it.id }, "max 0")
        assertEquals(emptyList<String>(), ShareShortcutRules.published(listOf(mara), -1).map { it.id }, "max < 0")
    }

    @Test
    fun `a returning shortcut id is eligible only while the chat could take a share`() {
        assertTrue(ShareShortcutRules.isEligible(mara), "Mara")
        assertTrue(ShareShortcutRules.isEligible(mara.copy(lastMessageAt = null)), "a published chat with no message")
        assertFalse(ShareShortcutRules.isEligible(mara.copy(blocked = true)), "blocked since publishing")
        assertFalse(ShareShortcutRules.isEligible(mara.copy(request = true)), "a request")
        assertFalse(ShareShortcutRules.isEligible(ConversationRow(id = "self", kind = ConversationKind.Self)), "self")
    }
}
