package app.msgr.core.chatlist

/**
 * Which conversations msgr publishes as direct-share targets (MSGR-28.2-ANDROID), pure so it tests on the JVM: the
 * launcher shows them in the share sheet's suggestion row, outside the app lock, so only chats a share may go to and
 * that carry a stored name are published — never Note to Self (no stored title; ChatListFormat names it), a blocked
 * chat or an unanswered message request, where a send is refused anyway.
 */
object ShareShortcutRules {
    /** The most shortcuts published even when the launcher allows more: the suggestion row shows only a few. */
    const val MAX_PUBLISHED = 8

    /**
     * True when a share may go straight to [row]: also the check a shortcut id coming back from the launcher is
     * re-derived against before anything is chosen, since the chat may have been blocked or deleted since publishing.
     */
    fun isEligible(row: ConversationRow): Boolean = !row.blocked &&
        !row.request &&
        row.kind != ConversationKind.Self &&
        !row.title.isNullOrBlank()

    /** The eligible chats that have a message, most recent first (ties by id), at most [max] of them. */
    fun published(
        rows: List<ConversationRow>,
        max: Int,
    ): List<ConversationRow> = rows
        .filter { isEligible(it) && it.lastMessageAt != null }
        .sortedWith(compareByDescending<ConversationRow> { it.lastMessageAt }.thenBy { it.id })
        .take(max.coerceAtLeast(0))
}
