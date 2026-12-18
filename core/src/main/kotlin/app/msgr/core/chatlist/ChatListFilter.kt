package app.msgr.core.chatlist

import java.util.Locale

/** One chip of the chat list's folder row: All, a user folder, or Unread. [key] is how the choice is persisted. */
sealed class ChatFilter(
    val key: String,
) {
    /** Every accepted conversation. */
    data object All : ChatFilter("all")

    /** Conversations with unread_count > 0. */
    data object Unread : ChatFilter("unread")

    /** Conversations filed in the folder [name]. */
    data class Folder(
        val name: String,
    ) : ChatFilter(FOLDER_PREFIX + name)

    /** Parsing the persisted [key]. */
    companion object {
        private const val FOLDER_PREFIX = "folder:"

        /** The filter persisted as [key]; anything unrecognised (or a missing value) falls back to [All]. */
        fun fromKey(key: String?): ChatFilter = when {
            key == Unread.key -> Unread
            key != null && key.startsWith(FOLDER_PREFIX) && key.length > FOLDER_PREFIX.length ->
                Folder(key.removePrefix(FOLDER_PREFIX))
            else -> All
        }
    }
}

/**
 * The chat list's local, in-memory filtering (MSGR-3.5-ANDROID): no network is involved, so search only ever sees
 * what is on this device. Message requests are never in the main list — they surface as the request banner — and a
 * blocked conversation (MSGR-5.6-ANDROID) is in neither: it is listed only under Privacy → Blocked users.
 */
object ChatListFilter {
    /**
     * Accepted (non-request), unblocked conversations matching [filter] and [query], keeping the input order.
     *
     * MSGR-33.9-ANDROID: a row whose id is in [locked] (it requires screenshot blocking while this phone allows
     * screenshots) is matched by its title ONLY — its preview text is not content this phone may search. [locked] is
     * REQUIRED so a caller cannot search a locked chat's preview by omission.
     */
    fun visible(
        rows: List<ConversationRow>,
        filter: ChatFilter,
        query: String,
        locked: Set<String>,
    ): List<ConversationRow> {
        val needle = query.trim().lowercase(Locale.ROOT)
        return rows
            .asSequence()
            .filter { !it.request && !it.blocked }
            .filter { matches(it, filter) }
            .filter { needle.isEmpty() || searchText(it, it.id in locked).contains(needle) }
            .toList()
    }

    /** How many message requests are waiting (the banner's N); a blocked one is not waiting for anything. */
    fun requestCount(rows: List<ConversationRow>): Int = rows.count { it.request && !it.blocked }

    private fun matches(
        row: ConversationRow,
        filter: ChatFilter,
    ): Boolean = when (filter) {
        ChatFilter.All -> true
        ChatFilter.Unread -> row.unreadCount > 0
        is ChatFilter.Folder -> row.folder == filter.name
    }

    // Case-insensitive over what the user sees: the display title and the rendered preview line (a locked row shows
    // no preview, so it searches by title alone).
    private fun searchText(
        row: ConversationRow,
        locked: Boolean,
    ): String {
        val title = ChatListFormat.displayTitle(row)
        val shown = if (locked) title else title + "\n" + ChatListFormat.preview(row).text
        return shown.lowercase(Locale.ROOT)
    }
}
