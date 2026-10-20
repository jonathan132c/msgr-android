package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.messaging.StoredLinkPreview

/**
 * msgr.db's message_link_previews table (migration 0013, MSGR-5.12-ANDROID) for MessageDao: at most one row per text
 * message. The thumbnail itself is an attachments row (0006) named by image_index, so it is never stored twice. Every
 * call runs on MessageDao's thread — msgr.db's single writer — inside its transactions; MessageDao's delete steps
 * remove a message's row with the message.
 */
internal class PreviewRows(
    private val sql: SupportSQLiteDatabase,
) {
    /** Inserts [preview] of [messageId], if any; MessageDao calls it inside the message's insert transaction. */
    fun insert(
        messageId: String,
        preview: StoredLinkPreview?,
    ) {
        if (preview == null) return
        sql.execSQL(
            """INSERT INTO message_link_previews (message_id, url, title, description, image_index)
                VALUES (?, ?, ?, ?, ?)""",
            arrayOf<Any?>(messageId, preview.url, preview.title, preview.description, preview.imageIndex),
        )
    }

    /** The previews of the messages named by [messageIds], by message id; chunked under SQLite's parameter limit. */
    fun ofMessages(messageIds: Collection<String>): Map<String, StoredLinkPreview> {
        val ids = messageIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        return buildMap {
            ids.chunked(IN_CHUNK).forEach { chunk ->
                val marks = chunk.joinToString(",") { "?" }
                sql
                    .query("$SELECT WHERE message_id IN ($marks)", chunk.toTypedArray<Any?>())
                    .use { cursor -> while (cursor.moveToNext()) put(cursor.getString(0), cursor.toPreview()) }
            }
        }
    }

    private companion object {
        const val SELECT = "SELECT message_id, url, title, description, image_index FROM message_link_previews"
        const val IN_CHUNK = 500
        const val URL = 1
        const val TITLE = 2
        const val DESCRIPTION = 3
        const val IMAGE_INDEX = 4

        fun Cursor.toPreview(): StoredLinkPreview = StoredLinkPreview(
            url = getString(URL),
            title = if (isNull(TITLE)) null else getString(TITLE),
            description = if (isNull(DESCRIPTION)) null else getString(DESCRIPTION),
            imageIndex = if (isNull(IMAGE_INDEX)) null else getInt(IMAGE_INDEX),
        )
    }
}
