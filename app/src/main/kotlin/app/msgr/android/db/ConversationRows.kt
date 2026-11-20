package app.msgr.android.db

import android.database.Cursor
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow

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
    )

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
    }
}
