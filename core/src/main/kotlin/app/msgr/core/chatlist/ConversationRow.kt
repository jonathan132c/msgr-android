package app.msgr.core.chatlist

import app.msgr.core.messaging.MessageStatus

/** What a conversation is with; stored as the conversations.kind TEXT the migration's CHECK allows. */
enum class ConversationKind(
    val sql: String,
) {
    Direct("direct"),
    Group("group"),
    Self("self"),
    ;

    /** Lookup from the stored TEXT. */
    companion object {
        /** The kind stored as [sql]; an unknown value reads as [Direct] rather than hiding the row. */
        fun fromSql(sql: String?): ConversationKind = entries.firstOrNull { it.sql == sql } ?: Direct
    }
}

/** What the last message was, as stored in conversations.preview_kind; decides how the preview line reads. */
enum class PreviewKind(
    val sql: String,
) {
    Text("text"),
    Voice("voice"),
    Photos("photos"),
    MissedCall("missed_call"),
    File("file"),

    /** A 1:1 call that ended (MSGR-8.2-ANDROID): "Voice call · m:ss" from meta `durationMs` (and `video`). */
    EndedCall("ended_call"),
    ;

    /** Lookup from the stored TEXT. */
    companion object {
        /** The kind stored as [sql], or null for a kind this build does not know (the preview text is shown). */
        fun fromSql(sql: String?): PreviewKind? = entries.firstOrNull { it.sql == sql }
    }
}

/**
 * One row of msgr.db's conversations table (migration 0002, MSGR-3.5-ANDROID). Plain data so the chat-list rules
 * (ordering, filters, preview strings, times) live in :core and unit-test on the JVM.
 *
 * [previewMeta] is a small JSON object whose keys depend on [previewKind]: `durationMs` (voice), `sender` and
 * `count` (photos), `fileName` (file), `video` (missed_call, ended_call) and `durationMs` (ended_call), and
 * `mention: true` when the last message mentions this user.
 */
data class ConversationRow(
    val id: String,
    val kind: ConversationKind = ConversationKind.Direct,
    val peerAci: String? = null,
    val title: String? = null,
    val pinned: Boolean = false,
    val folder: String? = null,
    val muted: Boolean = false,
    val request: Boolean = false,
    val unreadCount: Int = 0,
    val previewKind: String? = null,
    val previewText: String? = null,
    val previewMeta: String? = null,
    val lastMessageAt: Long? = null,
    val draft: String? = null,
    /** The disappearing-message timer in seconds, 0 = off (migration 0004, MSGR-3.6-ANDROID). */
    val expireTimerSeconds: Int = 0,
    /**
     * True when the user verified the peer's safety number (MSGR-2.6-ANDROID): derived from the identities table,
     * never stored on the conversation, and always false for groups and Note to Self. Draws the verified badge
     * on the avatar and after the name (MSGR-30.2-ANDROID).
     */
    val verified: Boolean = false,
    /**
     * The user blocked the peer (migration 0010, MSGR-5.6-ANDROID): the row is hidden from the chat list and the
     * request banner, sending to the peer is refused, and its envelopes are acknowledged and dropped undecrypted.
     */
    val blocked: Boolean = false,
    /**
     * The status of the conversation's newest message (MSGR-31.19-ANDROID), derived by the store from `messages` and
     * never written: [ChatListFormat.statusMark] draws a "sending" tick or "not sent" from it. Null with no message
     * or a row that has no status.
     */
    val lastStatus: MessageStatus? = null,
) {
    /** Id only: a row carries a title, preview and draft, none of which may reach a log line by accident. */
    override fun toString(): String = "ConversationRow(id=$id)"
}
