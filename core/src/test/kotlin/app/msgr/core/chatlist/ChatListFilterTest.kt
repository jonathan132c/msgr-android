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

    /** No chat is locked (the ordinary case); the lock cases pass their own set. */
    private fun visible(
        all: List<ConversationRow>,
        filter: ChatFilter,
        query: String,
        locked: Set<String> = emptySet(),
    ) = ChatListFilter.visible(all, filter, query, locked)

    @Test
    fun `All shows every accepted conversation in order and never a request`() {
        val shown = ids(visible(rows, ChatFilter.All, ""))

        assertEquals(listOf("mara", "dad", "work"), shown, "All showed $shown")
    }

    @Test
    fun `Unread drops rows whose unread count is zero`() {
        val shown = ids(visible(rows, ChatFilter.Unread, ""))

        assertEquals(listOf("mara"), shown, "Unread showed $shown")
    }

    @Test
    fun `a folder chip shows only that folder`() {
        val shown = ids(visible(rows, ChatFilter.Folder("Family"), ""))

        assertEquals(listOf("dad"), shown, "Family showed $shown")
    }

    @Test
    fun `search is case-insensitive over title and preview`() {
        val shown = ids(visible(rows, ChatFilter.All, "MARA"))

        assertEquals(listOf("mara", "dad"), shown, "search 'MARA' showed $shown")
    }

    @Test
    fun `search matches the rendered preview line, not the stored kind`() {
        val shown = ids(visible(rows, ChatFilter.All, "missed voice"))

        assertEquals(listOf("work"), shown, "search 'missed voice' showed $shown")
    }

    /** MSGR-33.9-ANDROID: a locked row is found by its title only; its preview text is not searchable. */
    @Test
    fun `a locked row matches by title and never by its preview text`() {
        val locked = setOf("dad")

        val byPreview = ids(visible(rows, ChatFilter.All, "tamara", locked))
        val byTitle = ids(visible(rows, ChatFilter.All, "dad", locked))
        val control = ids(visible(rows, ChatFilter.All, "tamara"))

        assertEquals(emptyList<String>(), byPreview, "a locked row's preview text matched: $byPreview")
        assertEquals(listOf("dad"), byTitle, "a locked row was not found by title: $byTitle")
        assertEquals(listOf("dad"), control, "the unlocked control no longer matches its preview: $control")
    }

    @Test
    fun `requests are counted for the banner`() {
        val count = ChatListFilter.requestCount(rows)

        assertEquals(1, count, "request count $count")
    }

    /** MSGR-5.6-ANDROID: a blocked conversation is in neither the list nor the request banner, under any filter. */
    @Test
    fun `a blocked conversation is hidden from every chip and search and is not a waiting request`() {
        val blocked = mara.copy(id = "blocked", blocked = true)
        val blockedRequest = stranger.copy(id = "blocked-req", blocked = true)
        val all = rows + blocked + blockedRequest

        val shown =
            listOf(ChatFilter.All, ChatFilter.Unread).flatMap { ids(visible(all, it, "")) } +
                ids(visible(all, ChatFilter.All, "mara"))

        assertEquals(listOf("mara", "dad", "work", "mara", "mara", "dad"), shown, "with blocked rows showed $shown")
        assertEquals(1, ChatListFilter.requestCount(all), "request count with a blocked request")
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
