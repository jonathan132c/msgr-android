package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The chat list's view of msgr.db (MSGR-3.5-ANDROID): the conversations and folders tables of migration 0002.
 *
 * There is no Room here, so change notification is explicit: every write goes through this class, runs on
 * [MsgrDb.dispatcher] (the one writer) and then bumps [version]; [conversations] and [folders] re-query on each bump.
 * A write that bypassed this class would never reach the screen — so nothing else touches these tables.
 */
class ConversationDao internal constructor(
    private val sql: SupportSQLiteDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val version = MutableStateFlow(0L)

    /** Every conversation, pinned first and then most recent first; re-emitted after every write. */
    val conversations: Flow<List<ConversationRow>> = version.map { onDb { sql.queryConversations() } }

    /** Folder names in their chip order (Work, Family, then any the user adds). */
    val folders: Flow<List<String>> = version.map { onDb { sql.queryFolders() } }

    /** Inserts [row], or replaces the row with the same id. */
    suspend fun upsert(row: ConversationRow) = write {
        sql.execSQL(
            """INSERT OR REPLACE INTO conversations (id, kind, peer_aci, title, pinned, folder, muted, request,
                unread_count, preview_kind, preview_text, preview_meta, last_message_at, draft)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            arrayOf<Any?>(
                row.id,
                row.kind.sql,
                row.peerAci,
                row.title,
                row.pinned.asInt(),
                row.folder,
                row.muted.asInt(),
                row.request.asInt(),
                row.unreadCount,
                row.previewKind,
                row.previewText,
                row.previewMeta,
                row.lastMessageAt,
                row.draft,
            ),
        )
    }

    /** Pins or unpins [id]; pinned rows sort above all others. */
    suspend fun setPinned(
        id: String,
        pinned: Boolean,
    ) = write { sql.execSQL("UPDATE conversations SET pinned = ? WHERE id = ?", arrayOf<Any?>(pinned.asInt(), id)) }

    /** Mutes or unmutes [id]. */
    suspend fun setMuted(
        id: String,
        muted: Boolean,
    ) = write { sql.execSQL("UPDATE conversations SET muted = ? WHERE id = ?", arrayOf<Any?>(muted.asInt(), id)) }

    /** Clears [id]'s unread count (locally; read receipts are a later ticket). */
    suspend fun markRead(id: String) = write {
        sql.execSQL("UPDATE conversations SET unread_count = 0 WHERE id = ?", arrayOf<Any?>(id))
    }

    /** Files [id] under [folder], or takes it out of every folder when null. */
    suspend fun moveToFolder(
        id: String,
        folder: String?,
    ) = write { sql.execSQL("UPDATE conversations SET folder = ? WHERE id = ?", arrayOf<Any?>(folder, id)) }

    /** Deletes [id] from this device only; nothing is sent to anyone. */
    suspend fun delete(id: String) = write { sql.execSQL("DELETE FROM conversations WHERE id = ?", arrayOf<Any?>(id)) }

    /**
     * The id of the direct conversation with [peerAci], creating it (titled with the aci until a profile name
     * exists) when there is none. One direct conversation per peer: a second call opens the first.
     */
    suspend fun createOrOpenDirect(peerAci: String): String = write {
        val existing =
            sql
                .query(
                    "SELECT id FROM conversations WHERE kind = ? AND peer_aci = ? LIMIT 1",
                    arrayOf<Any?>(ConversationKind.Direct.sql, peerAci),
                ).use { if (it.moveToFirst()) it.getString(0) else null }
        existing ?: UUID.randomUUID().toString().also { id ->
            sql.execSQL(
                """INSERT INTO conversations (id, kind, peer_aci, title, last_message_at)
                    VALUES (?, ?, ?, ?, ?)""",
                arrayOf<Any?>(id, ConversationKind.Direct.sql, peerAci, peerAci, clock()),
            )
        }
    }

    private suspend fun <T> write(block: () -> T): T {
        val result = onDb(block)
        version.update { it + 1 }
        return result
    }

    private suspend fun <T> onDb(block: () -> T): T = withContext(MsgrDb.dispatcher) { block() }

    private companion object {
        fun SupportSQLiteDatabase.queryConversations(): List<ConversationRow> = query(
            """SELECT id, kind, peer_aci, title, pinned, folder, muted, request, unread_count, preview_kind,
                preview_text, preview_meta, last_message_at, draft
                FROM conversations ORDER BY pinned DESC, last_message_at DESC""",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toRow())
            }
        }

        const val FOLDERS_SQL = "SELECT name FROM folders ORDER BY position, name"

        fun SupportSQLiteDatabase.queryFolders(): List<String> = query(FOLDERS_SQL).use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }

        fun Boolean.asInt(): Int = if (this) 1 else 0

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
        )
    }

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
    }
}
