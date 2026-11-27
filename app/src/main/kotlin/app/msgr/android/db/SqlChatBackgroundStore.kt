package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.conversation.ChatBackgroundStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * msgr.db's `conversation_backgrounds` table (migration 0021, MSGR-29.1-ANDROID) as :core's [ChatBackgroundStore]: each
 * conversation's chat background, its re-encoded image bytes inside SQLCipher. The table's ONLY writer, so its change
 * Flow ([changes]) never misses a write: like ConversationDao, every write bumps a version counter the Flow re-reads
 * on. ConversationDao.delete drops a deleted conversation's row through [removeNow] in its own transaction.
 *
 * Blocking, like SqlNicknameStore: every [ChatBackgroundStore] call runs on [MsgrDb.dispatcher]; the suspend halves hop
 * there themselves.
 */
class SqlChatBackgroundStore internal constructor(
    private val sql: SupportSQLiteDatabase,
) : ChatBackgroundStore {
    private val version = MutableStateFlow(0L)

    /** [conversationId]'s background bytes, or null for the default; re-read after every write to this table. */
    fun changes(conversationId: String): Flow<ByteArray?> = version.map {
        withContext(MsgrDb.dispatcher) { background(conversationId) }
    }

    override fun background(conversationId: String): ByteArray? = sql
        .query("SELECT image FROM conversation_backgrounds WHERE conversation_id = ?", arrayOf<Any?>(conversationId))
        .use { if (it.moveToFirst()) it.getBlob(0) else null }

    override fun set(
        conversationId: String,
        image: ByteArray,
        setAt: Long,
    ) {
        ChatBackgroundStore.requireStorable(image)
        sql.execSQL(
            "INSERT OR REPLACE INTO conversation_backgrounds (conversation_id, image, set_at) VALUES (?, ?, ?)",
            arrayOf<Any?>(conversationId, image, setAt),
        )
        version.update { it + 1 }
    }

    override fun remove(conversationId: String): Boolean = removeNow(conversationId)

    /** Sets [conversationId]'s background from any thread; see [set]. */
    suspend fun setAsync(
        conversationId: String,
        image: ByteArray,
        setAt: Long,
    ) = withContext(MsgrDb.dispatcher) { set(conversationId, image, setAt) }

    /** Restores [conversationId]'s default background from any thread; see [remove]. */
    suspend fun removeAsync(conversationId: String): Boolean = withContext(MsgrDb.dispatcher) { remove(conversationId) }

    /** Deletes [conversationId]'s row on the caller's thread (MsgrDb.dispatcher), inside the caller's transaction. */
    internal fun removeNow(conversationId: String): Boolean {
        val deleted = sql.delete(TABLE, "conversation_id = ?", arrayOf<Any?>(conversationId)) > 0
        if (deleted) version.update { it + 1 }
        return deleted
    }

    private companion object {
        const val TABLE = "conversation_backgrounds"
    }
}
