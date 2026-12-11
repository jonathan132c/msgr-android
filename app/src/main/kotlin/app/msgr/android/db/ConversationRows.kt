package app.msgr.android.db

import android.database.Cursor
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageStatus

/**
 * [ConversationDao]'s row decoder over its conversations SELECT list, split out of ConversationDao.kt for the
 * file-size cap (same package, same columns, same mapping).
 */
internal object ConversationRows {
    /** The one nullable-text read shared with [ConversationDao]. */
    fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    fun Cursor.toRow(): ConversationRow = ConversationRow(
        id = getString(Col.ID),
        kind = ConversationKind.fromSql(stringOrNull(Col.KIND)),
        peerAci = stringOrNull(Col.PEER_ACI),
        title = stringOrNull(Col.TITLE),
        pinned = getInt(Col.PINNED) != 0,
        folder = stringOrNull(Col.FOLDER),
        muted = getInt(Col.MUTED) != 0,
        request = getInt(Col.REQUEST) != 0,
        unreadCount = getInt(Col.UNREAD),
        previewKind = stringOrNull(Col.PREVIEW_KIND),
        previewText = stringOrNull(Col.PREVIEW_TEXT),
        previewMeta = stringOrNull(Col.PREVIEW_META),
        lastMessageAt = if (isNull(Col.LAST_MESSAGE_AT)) null else getLong(Col.LAST_MESSAGE_AT),
        draft = stringOrNull(Col.DRAFT),
        expireTimerSeconds = getInt(Col.EXPIRE_TIMER),
        verified = getInt(Col.VERIFIED) != 0,
        blocked = getInt(Col.BLOCKED) != 0,
        lastStatus = stringOrNull(Col.LAST_STATUS)?.let { sql -> MessageStatus.entries.firstOrNull { it.sql == sql } },
    )

    /**
     * The conversations SELECT, moved here from ConversationDao for its size (MSGR-31.19-ANDROID). `verified`
     * (MSGR-2.6-ANDROID) is derived: a direct conversation whose peer has identity rows, every one of them verified —
     * the same rule as SqlCipherProtocolStore.isVerified. Groups and Note to Self never are. `last_status` is the
     * status of the newest message (sent_at, then insert order, served by messages_by_conversation), which the chat
     * list's sending tick reads; MessageDao announces every status write through ConversationDao.notifyChanged.
     * `rowid` is appended after it by the scan query, so these stay the leading columns.
     */
    const val SELECT =
        """SELECT id, kind, peer_aci, title, pinned, folder, muted, request, unread_count, preview_kind,
            preview_text, preview_meta, last_message_at, draft, expire_timer_seconds, blocked,
            (kind = 'direct'
                AND EXISTS (SELECT 1 FROM identities i WHERE i.address = conversations.peer_aci)
                AND NOT EXISTS (
                    SELECT 1 FROM identities i WHERE i.address = conversations.peer_aci AND i.verified = 0
                )) AS verified,
            (SELECT m.status FROM messages m WHERE m.conversation_id = conversations.id
                ORDER BY m.sent_at DESC, m.rowid DESC LIMIT 1) AS last_status
            FROM conversations"""

    /** Column positions of the conversations query's SELECT list. */
    private object Col {
        const val ID = 0
        const val KIND = 1
        const val PEER_ACI = 2
        const val TITLE = 3
        const val PINNED = 4
        const val FOLDER = 5
        const val MUTED = 6
        const val REQUEST = 7
        const val UNREAD = 8
        const val PREVIEW_KIND = 9
        const val PREVIEW_TEXT = 10
        const val PREVIEW_META = 11
        const val LAST_MESSAGE_AT = 12
        const val DRAFT = 13
        const val EXPIRE_TIMER = 14
        const val BLOCKED = 15
        const val VERIFIED = 16
        const val LAST_STATUS = 17
    }
}
