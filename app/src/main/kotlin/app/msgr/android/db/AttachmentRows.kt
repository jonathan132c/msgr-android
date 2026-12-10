package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.StoredAttachment

/**
 * msgr.db's attachments table (migration 0006, MSGR-5.4-ANDROID) for MessageDao: one row per attachment of a message,
 * the pointer's key, nonce and digest inside SQLCipher. Every call runs on the caller's thread, which is MessageDao's —
 * msgr.db's single writer — and MessageDao bumps its own change version after a write.
 */
internal class AttachmentRows(
    private val sql: SupportSQLiteDatabase,
) {
    /** Inserts [attachments] of [messageId]; MessageDao calls it inside the message's insert transaction. */
    fun insert(
        messageId: String,
        attachments: List<StoredAttachment>,
    ) {
        attachments.forEach { attachment ->
            val pointer = attachment.pointer
            sql.execSQL(
                """INSERT INTO attachments (message_id, idx, attachment_id, key, nonce, digest, size, content_type,
                    file_name, duration_ms, view_once, width, height, state, outbox_file, expire_after_send_seconds)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                arrayOf<Any?>(
                    messageId,
                    attachment.index,
                    pointer.attachmentId,
                    pointer.key,
                    pointer.nonce,
                    pointer.digest,
                    pointer.size,
                    pointer.contentType,
                    pointer.fileName,
                    pointer.durationMs,
                    if (pointer.viewOnce) 1 else 0,
                    pointer.width,
                    pointer.height,
                    attachment.state.sql,
                    attachment.outboxFile,
                    pointer.expireAfterSendSeconds,
                ),
            )
        }
    }

    /** [messageId]'s attachments in index order. */
    fun of(messageId: String): List<StoredAttachment> = sql
        .query("$SELECT WHERE message_id = ? ORDER BY idx", arrayOf<Any?>(messageId))
        .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toAttachment()) } }

    /** Every attachment of [conversationId]'s messages, grouped by message id, each list in index order. */
    fun ofConversation(conversationId: String): Map<String, List<StoredAttachment>> = sql
        .query(
            "$SELECT WHERE message_id IN (SELECT id FROM messages WHERE conversation_id = ?) ORDER BY message_id, idx",
            arrayOf<Any?>(conversationId),
        ).use { cursor ->
            buildMap<String, MutableList<StoredAttachment>> {
                while (cursor.moveToNext()) {
                    getOrPut(cursor.getString(Col.MESSAGE)) { mutableListOf() } += cursor.toAttachment()
                }
            }
        }

    /**
     * The attachments of the messages named by [messageIds] only (the conversation screen's bounded window,
     * MSGR-11.18-ANDROID), grouped by message id, each list in index order.
     * Chunked under SQLite's bound-parameter limit.
     */
    fun ofMessages(messageIds: Collection<String>): Map<String, List<StoredAttachment>> {
        val ids = messageIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        return buildMap<String, MutableList<StoredAttachment>> {
            ids.chunked(IN_CHUNK).forEach { chunk ->
                val marks = chunk.joinToString(",") { "?" }
                sql
                    .query("$SELECT WHERE message_id IN ($marks) ORDER BY message_id, idx", chunk.toTypedArray<Any?>())
                    .use { cursor ->
                        while (cursor.moveToNext()) {
                            getOrPut(cursor.getString(Col.MESSAGE)) { mutableListOf() } += cursor.toAttachment()
                        }
                    }
            }
        }
    }

    /** Sets one attachment's state; false when there is no such attachment. */
    fun setState(
        messageId: String,
        index: Int,
        state: AttachmentState,
    ): Boolean = sql
        .compileStatement("UPDATE attachments SET state = ? WHERE message_id = ? AND idx = ?")
        .use { statement ->
            statement.bindString(1, state.sql)
            statement.bindString(2, messageId)
            statement.bindLong(BIND_INDEX, index.toLong())
            statement.executeUpdateDelete() > 0
        }

    /** Ids of every message with a Pending attachment. */
    fun pendingMessageIds(): List<String> = sql
        .query(PENDING, arrayOf<Any?>(AttachmentState.Pending.sql))
        .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private companion object {
        const val SELECT =
            """SELECT message_id, idx, attachment_id, key, nonce, digest, size, content_type, file_name, duration_ms,
                view_once, width, height, state, outbox_file, expire_after_send_seconds FROM attachments"""
        const val BIND_INDEX = 3
        const val IN_CHUNK = 500
        const val PENDING = "SELECT DISTINCT message_id FROM attachments WHERE state = ?"

        fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

        fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)

        fun Cursor.intOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)

        fun Cursor.toAttachment(): StoredAttachment = StoredAttachment(
            index = getInt(Col.INDEX),
            pointer =
            AttachmentPointer(
                attachmentId = getString(Col.ATTACHMENT_ID),
                key = getBlob(Col.KEY),
                nonce = getBlob(Col.NONCE),
                digest = getBlob(Col.DIGEST),
                size = getLong(Col.SIZE),
                contentType = getString(Col.CONTENT_TYPE),
                fileName = stringOrNull(Col.FILE_NAME),
                durationMs = longOrNull(Col.DURATION),
                viewOnce = getInt(Col.VIEW_ONCE) != 0,
                width = intOrNull(Col.WIDTH),
                height = intOrNull(Col.HEIGHT),
                expireAfterSendSeconds = intOrNull(Col.SEND_EXPIRY),
            ),
            state = AttachmentState.fromSql(stringOrNull(Col.STATE)),
            outboxFile = stringOrNull(Col.OUTBOX_FILE),
        )
    }

    /** Column positions of [SELECT]. */
    private object Col {
        const val MESSAGE = 0
        const val INDEX = 1
        const val ATTACHMENT_ID = 2
        const val KEY = 3
        const val NONCE = 4
        const val DIGEST = 5
        const val SIZE = 6
        const val CONTENT_TYPE = 7
        const val FILE_NAME = 8
        const val DURATION = 9
        const val VIEW_ONCE = 10
        const val WIDTH = 11
        const val HEIGHT = 12
        const val STATE = 13
        const val OUTBOX_FILE = 14
        const val SEND_EXPIRY = 15
    }
}
