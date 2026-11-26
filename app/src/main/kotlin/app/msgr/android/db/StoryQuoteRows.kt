package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.messaging.StoredStoryQuote
import app.msgr.core.messaging.StoryQuoteKind

/**
 * msgr.db's message_story_quotes table (migration 0019, MSGR-23.5-ANDROID) for MessageDao: at most one row per text
 * that replies to a story. Like [PreviewRows], every call runs on MessageDao's thread — msgr.db's single writer —
 * inside its transactions, and MessageDao's delete steps remove a message's row with the message.
 */
internal class StoryQuoteRows(
    private val sql: SupportSQLiteDatabase,
) {
    /** Inserts [quote] of [messageId], if any; MessageDao calls it inside the message's insert transaction. */
    fun insert(
        messageId: String,
        quote: StoredStoryQuote?,
    ) {
        if (quote == null) return
        sql.execSQL(
            """INSERT INTO message_story_quotes (message_id, author_aci, story_timestamp, kind, excerpt, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)""",
            arrayOf<Any?>(
                messageId,
                quote.authorAci,
                quote.storyTimestamp,
                quote.kind?.sql,
                quote.excerpt,
                quote.expiresAt,
            ),
        )
    }

    /**
     * Nulls the excerpt (the quoted story's text) of every quote expired by [expiredBy] — expires_at at or before it —
     * or of every quote when [expiredBy] is null; returns the rows changed. The quote row itself stays.
     */
    fun scrubExcerpts(expiredBy: Long?): Int {
        val statement =
            if (expiredBy == null) {
                sql.compileStatement("UPDATE message_story_quotes SET excerpt = NULL WHERE excerpt IS NOT NULL")
            } else {
                sql
                    .compileStatement(
                        "UPDATE message_story_quotes SET excerpt = NULL WHERE excerpt IS NOT NULL AND expires_at <= ?",
                    ).apply { bindLong(1, expiredBy) }
            }
        return statement.use { it.executeUpdateDelete() }
    }

    /** The quotes of the messages named by [messageIds], by message id; chunked under SQLite's parameter limit. */
    fun ofMessages(messageIds: Collection<String>): Map<String, StoredStoryQuote> {
        val ids = messageIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        return buildMap {
            ids.chunked(IN_CHUNK).forEach { chunk ->
                val marks = chunk.joinToString(",") { "?" }
                sql
                    .query("$SELECT WHERE message_id IN ($marks)", chunk.toTypedArray<Any?>())
                    .use { cursor -> while (cursor.moveToNext()) put(cursor.getString(0), cursor.toQuote()) }
            }
        }
    }

    private companion object {
        const val SELECT =
            "SELECT message_id, author_aci, story_timestamp, kind, excerpt, expires_at FROM message_story_quotes"
        const val IN_CHUNK = 500
        const val AUTHOR = 1
        const val TIMESTAMP = 2
        const val KIND = 3
        const val EXCERPT = 4
        const val EXPIRES_AT = 5

        fun Cursor.toQuote(): StoredStoryQuote = StoredStoryQuote(
            authorAci = getString(AUTHOR),
            storyTimestamp = getLong(TIMESTAMP),
            kind = StoryQuoteKind.fromSql(if (isNull(KIND)) null else getString(KIND)),
            excerpt = if (isNull(EXCERPT)) null else getString(EXCERPT),
            expiresAt = if (isNull(EXPIRES_AT)) null else getLong(EXPIRES_AT),
        )
    }
}
