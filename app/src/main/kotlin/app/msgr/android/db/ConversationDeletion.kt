package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.MessagePreview
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlinx.coroutines.withContext

/** Deletes chat history on the database writer, then hands its files back to the caller. */
internal class ConversationDeletion(
    private val sql: SupportSQLiteDatabase,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val settings: SettingsDao,
) {
    fun cutoff(peer: String): Long? = sql.query(
        "SELECT value FROM settings WHERE key = ?",
        arrayOf<Any?>(cutoffKey(peer)),
    ).use { if (it.moveToFirst()) it.getString(0).toLong() else null }

    suspend fun local(id: String): List<MessageRow> = withContext(MsgrDb.dispatcher) {
        delete(id)
    }

    suspend fun direct(peer: String, cutoff: Long): List<MessageRow> = withContext(MsgrDb.dispatcher) {
        if ((cutoff(peer) ?: -1) >= cutoff) return@withContext emptyList()
        sql.beginTransaction()
        try {
            val id = conversations.findDirectNow(peer)?.takeIf { it.kind == ConversationKind.Direct }?.id
            val removed = if (id == null) emptyList() else delete(id, cutoff)
            settings.putNow(cutoffKey(peer), cutoff.toString())
            sql.setTransactionSuccessful()
            removed
        } finally {
            sql.endTransaction()
        }
    }

    private suspend fun delete(id: String, cutoff: Long? = null): List<MessageRow> {
        sql.beginTransaction()
        try {
            val rows = messages.messages(id)
            val removed = rows.filter { cutoff == null || it.sentAt <= cutoff }
            val remaining = if (cutoff == null) emptyList() else rows.filter { it.sentAt > cutoff }
            if (remaining.isEmpty()) {
                messages.deleteConversationMessages(id)
                sql.execSQL("DELETE FROM pins WHERE conversation_id = ?", arrayOf<Any?>(id))
                conversations.delete(id)
            } else {
                messages.deleteMessages(removed.map { it.id })
                val latest = remaining.asReversed().firstNotNullOfOrNull { MessagePreview.of(it, null) }
                conversations.setPreviewNow(id, latest)
                val unread = remaining.count { it.receivedAt != null && it.status == MessageStatus.Delivered }
                sql.execSQL(
                    "UPDATE conversations SET draft = NULL, unread_count = ? WHERE id = ?",
                    arrayOf<Any?>(unread, id),
                )
            }
            sql.setTransactionSuccessful()
            return removed
        } finally {
            sql.endTransaction()
        }
    }

    private fun cutoffKey(peer: String) = "direct_disband:${peer.lowercase()}"
}
