package app.msgr.core.chatlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ChatListFilterTest {
    private val mara =
        ConversationRow(id = "mara", title = "Mara Okafor", unreadCount = 2, previewKind = "text", previewText = "Hi")
    private val dad =
        ConversationRow(id = "dad", title = "Dad", folder = "Family", previewKind = "text", previewText = "Ask Tamara")
    private val work = ConversationRow(id = "work", title = "Standup", folder = "Work", previewKind = "missed_call")
    private val stranger = ConversationRow(id = "req", title = "Unknown", request = true, unreadCount = 1)
    private val rows = listOf(mara, dad, work, stranger)

    private fun ids(list: List<ConversationRow>) = list.map { it.id }

    @Test
    fun `All shows every accepted conversation in order and never a request`() {
        val shown = ids(ChatListFilter.visible(rows, ChatFilter.All, ""))

        assertEquals(listOf("mara", "dad", "work"), shown, "All showed $shown")
    }

    @Test
    fun `Unread drops rows whose unread count is zero`() {
        val shown = ids(ChatListFilter.visible(rows, ChatFilter.Unread, ""))

        assertEquals(listOf("mara"), shown, "Unread showed $shown")
    }

    @Test
    fun `a folder chip shows only that folder`() {
        val shown = ids(ChatListFilter.visible(rows, ChatFilter.Folder("Family"), ""))

        assertEquals(listOf("dad"), shown, "Family showed $shown")
    }

    @Test
    fun `search is case-insensitive over title and preview`() {
        val shown = ids(ChatListFilter.visible(rows, ChatFilter.All, "MARA"))

        assertEquals(listOf("mara", "dad"), shown, "search 'MARA' showed $shown")
    }

    @Test
    fun `search matches the rendered preview line, not the stored kind`() {
        val shown = ids(ChatListFilter.visible(rows, ChatFilter.All, "missed voice"))

        assertEquals(listOf("work"), shown, "search 'missed voice' showed $shown")
    }

    @Test
    fun `requests are counted for the banner`() {
        val count = ChatListFilter.requestCount(rows)

        assertEquals(1, count, "request count $count")
    }

    @Test
    fun `the persisted chip key round-trips and unknown keys fall back to All`() {
        listOf(ChatFilter.All, ChatFilter.Unread, ChatFilter.Folder("Work")).forEach { filter ->
            val back = ChatFilter.fromKey(filter.key)
            assertEquals(filter, back, "key ${filter.key} read back as $back")
        }
        assertEquals(ChatFilter.All, ChatFilter.fromKey("bogus"), "unknown key did not fall back to All")
        assertEquals(ChatFilter.All, ChatFilter.fromKey(null), "missing key did not fall back to All")
    }
}
