package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.profile.NicknameStore
import app.msgr.core.profile.StoredNickname
import kotlinx.coroutines.withContext

/**
 * msgr.db's `nicknames` table (migration 0017, MSGR-18.4-ANDROID) as :core's [NicknameStore]: the private nickname this
 * account gave each peer, keyed by the peer's aci, with the timestamp of the last change. The table's ONLY writer.
 *
 * Blocking, like ProfileDao: every [NicknameStore] call runs on [MsgrDb.dispatcher] (Messaging wraps this class with
 * dbHopping). An applied change — a local save or remove, or an incoming nicknameSync — commits in ONE transaction with
 * the retitle of the peer's direct conversation through [profiles] (ProfileDao reads the nickname with the contact and
 * stays the only writer of contacts; ConversationDao the only writer of conversations), so the chat list, the
 * conversation header and the contact profile all follow it, and every contact flow re-reads.
 */
class SqlNicknameStore internal constructor(
    private val sql: SupportSQLiteDatabase,
    private val profiles: ProfileDao,
) : NicknameStore {
    override fun nickname(peerAci: String): StoredNickname? = sql
        .query("SELECT nickname, updated_at FROM nicknames WHERE peer_aci = ?", arrayOf<Any?>(peerAci))
        .use { if (it.moveToFirst()) StoredNickname(it.getString(0), it.getLong(1)) else null }

    override fun apply(
        peerAci: String,
        nickname: String,
        timestamp: Long,
    ): Boolean {
        sql.beginTransaction()
        try {
            val stored = nickname(peerAci)
            val newer = stored == null || timestamp > stored.updatedAt
            if (newer) {
                sql.execSQL(
                    "INSERT OR REPLACE INTO nicknames (peer_aci, nickname, updated_at) VALUES (?, ?, ?)",
                    arrayOf<Any?>(peerAci, nickname, timestamp),
                )
                profiles.ensureRowNow(peerAci)
                profiles.retitleNow(peerAci)
            }
            sql.setTransactionSuccessful()
            return newer
        } finally {
            sql.endTransaction()
        }
    }

    /** [peerAci]'s last change, from any thread (the contact profile's sheet). */
    suspend fun nicknameAsync(peerAci: String): StoredNickname? = withContext(MsgrDb.dispatcher) { nickname(peerAci) }
}
