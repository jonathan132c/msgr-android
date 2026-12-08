package app.msgr.android.db

import android.database.Cursor
import app.msgr.core.content.Quote
import app.msgr.core.messaging.MessageActionStore
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.OutboxEntry

/**
 * [MessageDao]'s SQL text and cursor mappers, split out of MessageDao.kt for the file-size cap (same package, same
 * values): the messages/outbox SELECTs, the reaction/edit/pin target lookup, the per-message delete steps, and the
 * row decoders over [SELECT_MESSAGES]'s column order.
 */
internal object MessageSql {
    const val SELECT_MESSAGES =
        """SELECT id, conversation_id, sender_aci, sent_at, received_at, body, status, quote_author_aci,
            quote_sent_at, quote_text, edited_at, expire_at, kind, read_at, expire_timer_seconds, backup_excluded
            FROM messages"""
    const val SELECT_OUTBOX = "SELECT message_id, attempts, next_attempt_at FROM outbox"

    /** The kinds a reaction, edit or pin may name (MSGR-5.6-ANDROID), as bound arguments of [FIND_TARGET]. */
    val TARGET_KINDS: List<String> = MessageActionStore.TARGET_KINDS.map { it.sql }
    val FIND_TARGET =
        "$SELECT_MESSAGES WHERE conversation_id = ? AND sender_aci = ? AND sent_at = ? AND kind IN (" +
            TARGET_KINDS.joinToString(",") { "?" } + ") LIMIT 1"

    /**
     * What deleting one message ?1 takes, in order (MSGR-11.26-ANDROID): the quoted-text copy in every reply of the
     * same conversation that quotes it (author + timestamp, read from the row before it goes), its attachment and
     * outbox rows, its reactions, edits and pins (MSGR-5.6-ANDROID: nothing of an expired message outlives it),
     * then the row itself — the last step's count is the rows deleted.
     */
    val DELETE_STEPS =
        listOf(
            """UPDATE messages SET quote_text = NULL
                WHERE conversation_id = (SELECT conversation_id FROM messages WHERE id = ?1)
                AND quote_author_aci = (SELECT sender_aci FROM messages WHERE id = ?1)
                AND quote_sent_at = (SELECT sent_at FROM messages WHERE id = ?1)
                AND quote_text IS NOT NULL""",
            "DELETE FROM attachments WHERE message_id = ?1",
            "DELETE FROM outbox WHERE message_id = ?1",
            "DELETE FROM reactions WHERE message_id = ?1",
            "DELETE FROM message_edits WHERE message_id = ?1",
            "DELETE FROM pins WHERE message_id = ?1",
            "DELETE FROM message_link_previews WHERE message_id = ?1",
            "DELETE FROM message_story_quotes WHERE message_id = ?1",
            "DELETE FROM messages WHERE id = ?1",
        )

    /**
     * What deleting EVERY message of conversation ?1 takes, set-based (MSGR-33.13-ANDROID: a disbanded group's wipe):
     * [DELETE_STEPS]' child tables keyed on the conversation's ids, then the rows — the last step's count is the rows
     * deleted. No quote scrub: every reply that could quote a deleted row is in the conversation and goes too.
     */
    val DELETE_CONVERSATION_STEPS =
        DELETE_STEPS.drop(1).map { step ->
            step
                .replace("message_id = ?1", "message_id IN (SELECT id FROM messages WHERE conversation_id = ?1)")
                .replace("WHERE id = ?1", "WHERE conversation_id = ?1")
        }

    /** sent_at values bound per IN (...) query: well under SQLite's 999 bound-parameter floor. */
    const val IN_CHUNK = 500

    private fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    private fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)

    fun Cursor.toMessage(): MessageRow {
        val quoteAuthor = stringOrNull(Col.QUOTE_AUTHOR)
        val quoteSentAt = longOrNull(Col.QUOTE_SENT_AT)
        return MessageRow(
            id = getString(Col.ID),
            conversationId = getString(Col.CONVERSATION),
            senderAci = getString(Col.SENDER),
            sentAt = getLong(Col.SENT_AT),
            receivedAt = longOrNull(Col.RECEIVED_AT),
            body = stringOrNull(Col.BODY),
            status = MessageStatus.fromSql(stringOrNull(Col.STATUS)),
            quote =
            if (quoteAuthor != null && quoteSentAt != null) {
                Quote(quoteSentAt, quoteAuthor, stringOrNull(Col.QUOTE_TEXT).orEmpty())
            } else {
                null
            },
            editedAt = longOrNull(Col.EDITED_AT),
            expireAt = longOrNull(Col.EXPIRE_AT),
            kind = MessageKind.fromSql(stringOrNull(Col.KIND)),
            readAt = longOrNull(Col.READ_AT),
            expireTimerSeconds = getInt(Col.EXPIRE_TIMER),
            backupExcluded = getInt(Col.BACKUP_EXCLUDED) != 0,
        )
    }

    fun Cursor.toOutbox(): OutboxEntry = OutboxEntry(getString(0), getInt(1), getLong(2))

    /** Column positions of [SELECT_MESSAGES]. */
    private object Col {
        const val ID = 0
        const val CONVERSATION = 1
        const val SENDER = 2
        const val SENT_AT = 3
        const val RECEIVED_AT = 4
        const val BODY = 5
        const val STATUS = 6
        const val QUOTE_AUTHOR = 7
        const val QUOTE_SENT_AT = 8
        const val QUOTE_TEXT = 9
        const val EDITED_AT = 10
        const val EXPIRE_AT = 11
        const val KIND = 12
        const val READ_AT = 13
        const val EXPIRE_TIMER = 14
        const val BACKUP_EXCLUDED = 15
    }
}
