package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryJson
import app.msgr.core.content.StoryText
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * msgr.db's `stories` table (migration 0018, MSGR-23.2-ANDROID) as :core's [StoryStore]: one row per received story,
 * keyed by (author_aci, timestamp), inside SQLCipher — an attachment story's pointer (key included) only as
 * attachment_json, never a file. The table's ONLY writer.
 *
 * Blocking like the other DAOs: every [StoryStore] call runs on [MsgrDb.dispatcher]. Every write that changed a row
 * bumps [version], so [observe] — the Stories tab — re-reads.
 */
// detekt TooManyFunctions: the StoryStore seam's seven methods, their from-any-thread twins and the row codec — one DAO
// per table is the module's shape. ReturnCount: read() is a guard-clause row decoder, each unreadable column a null.
@Suppress("TooManyFunctions", "ReturnCount")
class StoryDao internal constructor(
    private val sql: SupportSQLiteDatabase,
) : StoryStore {
    private val version = MutableStateFlow(0L)

    /** Every stored story, re-read on each write (the tab filters expired ones at its own pinned now). */
    val observe: Flow<List<StoredStory>> = version.map { withContext(MsgrDb.dispatcher) { all() } }

    override fun insert(story: StoredStory): Boolean {
        val text = story.text
        val values =
            arrayOf<Any?>(
                story.authorAci,
                story.timestamp,
                story.groupId,
                text?.body,
                text?.background,
                text?.font?.wire,
                story.attachment?.let(StoryJson::pointerJson),
                story.caption,
                story.linkUrl,
                story.receivedAt,
                story.expiresAt,
                if (story.viewed) 1 else 0,
            )
        val inserted =
            sql.compileStatement(
                "INSERT OR IGNORE INTO stories (author_aci, timestamp, group_id, body, background, font, " +
                    "attachment_json, caption, link_url, received_at, expires_at, viewed) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            ).use { statement ->
                values.forEachIndexed { index, value -> bind(statement, index + 1, value) }
                statement.executeInsert() != -1L
            }
        if (inserted) changed()
        return inserted
    }

    override fun all(): List<StoredStory> = sql.query("SELECT $COLUMNS FROM stories ORDER BY timestamp DESC").use {
        generateSequence { if (it.moveToNext()) read(it) else null }.filterNotNull().toList()
    }

    override fun find(
        authorAci: String,
        timestamp: Long,
    ): StoredStory? = sql.query(
        "SELECT $COLUMNS FROM stories WHERE author_aci = ? AND timestamp = ?",
        arrayOf<Any?>(authorAci, timestamp),
    ).use { if (it.moveToNext()) read(it) else null }

    override fun markViewed(
        authorAci: String,
        timestamp: Long,
    ) {
        val count =
            sql.compileStatement("UPDATE stories SET viewed = 1 WHERE author_aci = ? AND timestamp = ? AND viewed = 0")
                .use { statement ->
                    statement.bindString(1, authorAci)
                    statement.bindLong(2, timestamp)
                    statement.executeUpdateDelete()
                }
        if (count > 0) changed()
    }

    override fun deleteExpired(now: Long): List<StoredStory> = deleteWhere("expires_at <= ?", arrayOf<Any?>(now))

    override fun deleteAll(): List<StoredStory> = deleteWhere("1 = 1", emptyArray())

    override fun delete(
        authorAci: String,
        timestamp: Long,
    ): Boolean {
        val count =
            sql.compileStatement("DELETE FROM stories WHERE author_aci = ? AND timestamp = ?").use { statement ->
                statement.bindString(1, authorAci)
                statement.bindLong(2, timestamp)
                statement.executeUpdateDelete()
            }
        if (count > 0) changed()
        return count > 0
    }

    /** [deleteExpired] from any thread (the tab's open and the expiry timer). */
    suspend fun deleteExpiredAsync(now: Long): List<StoredStory> = withContext(MsgrDb.dispatcher) { deleteExpired(now) }

    /** [deleteAll] from any thread (Privacy's Stories switch turned off). */
    suspend fun deleteAllAsync(): List<StoredStory> = withContext(MsgrDb.dispatcher) { deleteAll() }

    /** [nextExpiry] from any thread. */
    suspend fun nextExpiryAsync(): Long? = withContext(MsgrDb.dispatcher) { nextExpiry() }

    override fun nextExpiry(): Long? = sql.query("SELECT MIN(expires_at) FROM stories").use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
    }

    /**
     * Reads then deletes the rows matching [where] in ONE transaction with one [version] bump, returning the ones that
     * decode (what the file sweep can name). MSGR-11.157-ANDROID: the DELETE runs by its WHERE clause whether or not
     * the rows decode, so a due row this build never wrote cannot stay behind and keep [nextExpiry] in the past.
     */
    private fun deleteWhere(
        where: String,
        args: Array<Any?>,
    ): List<StoredStory> {
        sql.beginTransaction()
        try {
            // Every row is visited: a row that does not decode is skipped, never the end of the read, so a decodable
            // due story after it still reaches the file sweep.
            val gone =
                sql.query("SELECT $COLUMNS FROM stories WHERE $where", args).use {
                    buildList { while (it.moveToNext()) read(it)?.let(::add) }
                }
            val removed =
                sql.compileStatement("DELETE FROM stories WHERE $where").use { statement ->
                    args.forEachIndexed { index, value -> bind(statement, index + 1, value) }
                    statement.executeUpdateDelete()
                }
            sql.setTransactionSuccessful()
            if (removed > 0) changed()
            return gone
        } finally {
            sql.endTransaction()
        }
    }

    /** One row, or null when its stored face no longer reads (a row this build never wrote). */
    private fun read(cursor: Cursor): StoredStory? {
        val text =
            if (cursor.isNull(BODY)) {
                null
            } else {
                val font = StoryFont.entries.firstOrNull { it.wire == cursor.getString(FONT) } ?: return null
                val background = cursor.getString(BACKGROUND)?.takeIf { it in StoryText.BACKGROUNDS } ?: return null
                StoryText(cursor.getString(BODY), background, font)
            }
        val attachment = cursor.stringOrNull(ATTACHMENT)?.let { StoryJson.pointerFromJson(it) ?: return null }
        if ((text == null) == (attachment == null)) return null
        return StoredStory(
            authorAci = cursor.getString(AUTHOR),
            timestamp = cursor.getLong(TIMESTAMP),
            groupId = cursor.stringOrNull(GROUP),
            text = text,
            attachment = attachment,
            caption = cursor.stringOrNull(CAPTION),
            linkUrl = cursor.stringOrNull(LINK),
            receivedAt = cursor.getLong(RECEIVED),
            expiresAt = cursor.getLong(EXPIRES),
            viewed = cursor.getInt(VIEWED) != 0,
        )
    }

    private fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    private fun bind(
        statement: SupportSQLiteStatement,
        index: Int,
        value: Any?,
    ) {
        when (value) {
            null -> statement.bindNull(index)
            is String -> statement.bindString(index, value)
            is Long -> statement.bindLong(index, value)
            is Int -> statement.bindLong(index, value.toLong())
            else -> error("unsupported bind type")
        }
    }

    private fun changed() = version.update { it + 1 }

    private companion object {
        const val COLUMNS =
            "author_aci, timestamp, group_id, body, background, font, attachment_json, caption, link_url, " +
                "received_at, expires_at, viewed"
        const val AUTHOR = 0
        const val TIMESTAMP = 1
        const val GROUP = 2
        const val BODY = 3
        const val BACKGROUND = 4
        const val FONT = 5
        const val ATTACHMENT = 6
        const val CAPTION = 7
        const val LINK = 8
        const val RECEIVED = 9
        const val EXPIRES = 10
        const val VIEWED = 11
    }
}
