package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.chatlist.DeletedFolder
import app.msgr.core.chatlist.FolderRecord

/**
 * The folder SQL of msgr.db (MSGR-3.14-ANDROID) over migration 0002's `folders (name PK, position)` and
 * `conversations.folder`. Only [ConversationDao] calls these — inside its transactions, followed by its one change
 * bump — so the chat list and the Chat folders screen never miss a folder write.
 */
internal object FolderRows {
    fun records(sql: SupportSQLiteDatabase): List<FolderRecord> = sql
        .query("SELECT name, position FROM folders ORDER BY position, name")
        .use { cursor ->
            buildList { while (cursor.moveToNext()) add(FolderRecord(cursor.getString(0), cursor.getInt(1))) }
        }

    fun chatCounts(sql: SupportSQLiteDatabase): Map<String, Int> = sql
        .query("SELECT folder, COUNT(*) FROM conversations WHERE folder IS NOT NULL GROUP BY folder")
        .use { cursor -> buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getInt(1)) } }

    fun conversationsIn(
        sql: SupportSQLiteDatabase,
        name: String,
    ): Set<String> = sql
        .query("SELECT id FROM conversations WHERE folder = ?", arrayOf<Any?>(name))
        .use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    /** Capture, un-file, delete, compact; null (nothing written) when [name] is not a folder. */
    fun delete(
        sql: SupportSQLiteDatabase,
        name: String,
    ): DeletedFolder? {
        val position = position(sql, name) ?: return null
        val ids = conversationsIn(sql, name)
        sql.execSQL("UPDATE conversations SET folder = NULL WHERE folder = ?", arrayOf<Any?>(name))
        sql.execSQL("DELETE FROM folders WHERE name = ?", arrayOf<Any?>(name))
        sql.execSQL("UPDATE folders SET position = position - 1 WHERE position > ?", arrayOf<Any?>(position))
        return DeletedFolder(name, position, ids)
    }

    /** Reopen the position, re-insert, re-file the captured ids that still exist; false when the name is taken. */
    fun restore(
        sql: SupportSQLiteDatabase,
        deleted: DeletedFolder,
    ): Boolean {
        if (position(sql, deleted.name) != null) return false
        val end =
            sql.query("SELECT COALESCE(MAX(position) + 1, 0) FROM folders").use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
        val position = deleted.position.coerceIn(0, end)
        sql.execSQL("UPDATE folders SET position = position + 1 WHERE position >= ?", arrayOf<Any?>(position))
        sql.execSQL("INSERT INTO folders (name, position) VALUES (?, ?)", arrayOf<Any?>(deleted.name, position))
        deleted.conversationIds.forEach { id ->
            // An id deleted meanwhile matches no row: only conversations that still exist are re-filed.
            sql.execSQL("UPDATE conversations SET folder = ? WHERE id = ?", arrayOf<Any?>(deleted.name, id))
        }
        return true
    }

    fun rename(
        sql: SupportSQLiteDatabase,
        from: String,
        to: String,
    ): Boolean {
        if (position(sql, from) == null || position(sql, to) != null) return false
        sql.execSQL("UPDATE folders SET name = ? WHERE name = ?", arrayOf<Any?>(to, from))
        sql.execSQL("UPDATE conversations SET folder = ? WHERE folder = ?", arrayOf<Any?>(to, from))
        return true
    }

    fun create(
        sql: SupportSQLiteDatabase,
        name: String,
    ): Boolean {
        if (position(sql, name) != null) return false
        sql.execSQL(
            "INSERT INTO folders (name, position) VALUES (?, (SELECT COALESCE(MAX(position) + 1, 0) FROM folders))",
            arrayOf<Any?>(name),
        )
        return true
    }

    private fun position(
        sql: SupportSQLiteDatabase,
        name: String,
    ): Int? = sql
        .query("SELECT position FROM folders WHERE name = ?", arrayOf<Any?>(name))
        .use { if (it.moveToFirst()) it.getInt(0) else null }
}
