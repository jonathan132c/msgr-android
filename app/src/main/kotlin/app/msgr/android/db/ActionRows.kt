package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.messaging.MessageEdit
import app.msgr.core.messaging.PinCursor
import app.msgr.core.messaging.StoredPin
import app.msgr.core.messaging.StoredReaction

/**
 * msgr.db's reactions, message_edits, pins and reports tables (migration 0010, MSGR-5.6-ANDROID) for MessageDao. Every
 * call runs on the caller's thread, which is MessageDao's — msgr.db's single writer — and MessageDao bumps its own
 * change version after a write. The rules (who may react or edit, the 3-pin cap) live in :core; this is storage.
 */
// detekt TooManyFunctions: MessageDao's side tables (0010, and 0011's backup_media) in one storage helper.
@Suppress("TooManyFunctions")
internal class ActionRows(
    private val sql: SupportSQLiteDatabase,
) {
    /** Sets [authorAci]'s one reaction on [messageId] — the primary key makes a second one replace the first. */
    fun putReaction(
        messageId: String,
        authorAci: String,
        emoji: String,
    ) = sql.execSQL(
        "INSERT OR REPLACE INTO reactions (message_id, author_aci, emoji) VALUES (?, ?, ?)",
        arrayOf<Any?>(messageId, authorAci, emoji),
    )

    /** Deletes [authorAci]'s reaction on [messageId]; true when there was one. */
    fun removeReaction(
        messageId: String,
        authorAci: String,
    ): Boolean {
        val deleted = sql.delete("reactions", "message_id = ? AND author_aci = ?", arrayOf<Any?>(messageId, authorAci))
        return deleted > 0
    }

    /** The reactions on [messageIds], by message, author order; chunked under SQLite's bound-parameter limit. */
    fun reactions(messageIds: Collection<String>): Map<String, List<StoredReaction>> = messageIds
        .distinct()
        .chunked(IN_CHUNK)
        .flatMap { chunk ->
            val marks = chunk.joinToString(",") { "?" }
            sql
                .query(
                    "SELECT message_id, author_aci, emoji FROM reactions WHERE message_id IN ($marks)",
                    chunk.toTypedArray<Any?>(),
                ).use { c ->
                    buildList {
                        while (c.moveToNext()) add(StoredReaction(c.getString(0), c.getString(1), c.getString(2)))
                    }
                }
        }.sortedBy { it.authorAci }
        .groupBy { it.messageId }

    /** Bounded backup scan; the primary key gives each author a unique cursor per message. */
    fun reactionsPage(messageId: String, afterAuthor: String?, limit: Int): List<StoredReaction> {
        require(limit > 0)
        return sql.query(
            "SELECT author_aci, emoji FROM reactions WHERE message_id = ? AND (? IS NULL OR author_aci > ?) " +
                "ORDER BY author_aci LIMIT ?",
            arrayOf<Any?>(messageId, afterAuthor, afterAuthor, limit),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(StoredReaction(messageId, cursor.getString(0), cursor.getString(1)))
            }
        }
    }

    /** Bounded pin scan, including timestamp ties. */
    fun pinsPage(conversationId: String, after: PinCursor?, limit: Int): List<StoredPin> {
        require(limit > 0)
        return sql.query(
            "SELECT message_id, pinned_at FROM pins WHERE conversation_id = ? AND " +
                "(? IS NULL OR pinned_at > ? OR (pinned_at = ? AND message_id > ?)) " +
                "ORDER BY pinned_at, message_id LIMIT ?",
            arrayOf<Any?>(conversationId, after?.pinnedAt, after?.pinnedAt, after?.pinnedAt, after?.messageId, limit),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(StoredPin(conversationId, cursor.getString(0), cursor.getLong(1)))
            }
        }
    }

    /** Archives [oldBody] of [messageId] as replaced at [replacedAt]; called inside the edit's transaction. */
    fun archiveBody(
        messageId: String,
        oldBody: String?,
        replacedAt: Long,
    ) = sql.execSQL(
        "INSERT INTO message_edits (message_id, body, replaced_at) VALUES (?, ?, ?)",
        arrayOf<Any?>(messageId, oldBody, replacedAt),
    )

    /** The bodies edits replaced on [messageId], oldest first. */
    fun edits(messageId: String): List<MessageEdit> = sql
        .query(
            "SELECT body, replaced_at FROM message_edits WHERE message_id = ? ORDER BY replaced_at, rowid",
            arrayOf<Any?>(messageId),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(MessageEdit(messageId, if (c.isNull(0)) null else c.getString(0), c.getLong(1)))
                }
            }
        }

    /** Pins [messageId] in [conversationId]; an existing pin keeps its pinned_at. */
    fun putPin(
        conversationId: String,
        messageId: String,
        pinnedAt: Long,
    ) = sql.execSQL(
        "INSERT OR IGNORE INTO pins (conversation_id, message_id, pinned_at) VALUES (?, ?, ?)",
        arrayOf<Any?>(conversationId, messageId, pinnedAt),
    )

    /** Unpins [messageId] from [conversationId]; true when it was pinned. */
    fun removePin(
        conversationId: String,
        messageId: String,
    ): Boolean {
        val args = arrayOf<Any?>(conversationId, messageId)
        val deleted = sql.delete("pins", "conversation_id = ? AND message_id = ?", args)
        return deleted > 0
    }

    /** [conversationId]'s pins, oldest first. */
    fun pins(conversationId: String): List<StoredPin> = sql
        .query(
            "SELECT message_id, pinned_at FROM pins WHERE conversation_id = ? ORDER BY pinned_at, message_id",
            arrayOf<Any?>(conversationId),
        ).use { c -> buildList { while (c.moveToNext()) add(StoredPin(conversationId, c.getString(0), c.getLong(1))) } }

    /** Records a local report of [aci]. */
    fun insertReport(
        aci: String,
        reportedAt: Long,
    ) = sql.execSQL("INSERT INTO reports (aci, reported_at) VALUES (?, ?)", arrayOf<Any?>(aci, reportedAt))

    /** When [aci] was reported, latest first. */
    fun reports(aci: String): List<Long> = sql
        .query("SELECT reported_at FROM reports WHERE aci = ? ORDER BY reported_at DESC", arrayOf<Any?>(aci))
        .use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    /** True when [attachmentId]'s paid-tier media copy was uploaded (0011's backup_media, MSGR-9.2-ANDROID). */
    fun isMediaBackedUp(attachmentId: String): Boolean = sql
        .query("SELECT 1 FROM backup_media WHERE id = ? LIMIT 1", arrayOf<Any?>(attachmentId))
        .use { it.moveToFirst() }

    /** Records [attachmentId]'s upload at [uploadedAt]; an existing row keeps its first time. */
    fun markMediaBackedUp(
        attachmentId: String,
        uploadedAt: Long,
    ) = sql.execSQL(
        "INSERT OR IGNORE INTO backup_media (id, uploaded_at) VALUES (?, ?)",
        arrayOf<Any?>(attachmentId, uploadedAt),
    )

    /** Forgets every uploaded media copy (backups turned off). */
    fun clearMediaBackups() = sql.execSQL("DELETE FROM backup_media")

    private companion object {
        /** Message ids bound per IN (...) query: well under SQLite's 999 bound-parameter floor. */
        const val IN_CHUNK = 500
    }
}
