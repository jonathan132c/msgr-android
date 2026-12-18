package app.msgr.android.db

import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.screenshots.RequirementApplied
import app.msgr.core.screenshots.RequirementDirection
import app.msgr.core.screenshots.ScreenshotPolicyStore
import app.msgr.core.screenshots.StoredRequirement
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * msgr.db's screenshot-privacy tables (migration 0024, MSGR-33.9-ANDROID) as :core's [ScreenshotPolicyStore]:
 * `screenshot_requirements` (each direct chat's two requirements, newest document wins per direction),
 * `screenshot_lock_reports` (the lock state each of the peer's devices last reported) and `screenshot_lock_sent` (what
 * this device last sent). The three tables' ONLY writer. Plain flags and timestamps: nothing here is message content.
 *
 * Blocking, like ProfileDao: every [ScreenshotPolicyStore] call runs on [MsgrDb.dispatcher] (Messaging wraps this class
 * with dbHopping). Every committed write bumps a version counter, which the Flow readers below re-query on — so the
 * conversation screen, the chat list and the contact profile follow a policy or a lock report the moment it lands.
 */
@Suppress("TooManyFunctions")
class SqlScreenshotPolicyStore internal constructor(
    private val sql: SupportSQLiteDatabase,
) : ScreenshotPolicyStore {
    private val version = MutableStateFlow(0L)

    private fun changed() = version.update { it + 1 }

    override fun applyRequirement(
        peerAci: String,
        direction: RequirementDirection,
        required: Boolean,
        timestamp: Long,
    ): RequirementApplied {
        sql.beginTransaction()
        try {
            val before = requirement(peerAci, direction)
            if (before != null && timestamp <= before.updatedAt) return RequirementApplied.Stale
            sql.execSQL(
                """INSERT OR REPLACE INTO screenshot_requirements (peer_aci, direction, required, updated_at)
                    VALUES (?, ?, ?, ?)""",
                arrayOf<Any?>(peerAci, direction.sql, if (required) 1 else 0, timestamp),
            )
            sql.setTransactionSuccessful()
            val changedValue = (before?.required ?: false) != required
            return if (changedValue) RequirementApplied.Changed else RequirementApplied.Unchanged
        } finally {
            sql.endTransaction()
            changed()
        }
    }

    override fun requirement(
        peerAci: String,
        direction: RequirementDirection,
    ): StoredRequirement? = sql
        .query(
            "SELECT required, updated_at FROM screenshot_requirements WHERE peer_aci = ? AND direction = ?",
            arrayOf<Any?>(peerAci, direction.sql),
        ).use { if (it.moveToFirst()) StoredRequirement(it.getInt(0) != 0, it.getLong(1)) else null }

    override fun applyLockReport(
        peerAci: String,
        deviceId: Int,
        locked: Boolean,
        timestamp: Long,
    ): Boolean {
        sql.beginTransaction()
        try {
            val before =
                sql
                    .query(
                        "SELECT updated_at FROM screenshot_lock_reports WHERE peer_aci = ? AND device_id = ?",
                        arrayOf<Any?>(peerAci, deviceId),
                    ).use { if (it.moveToFirst()) it.getLong(0) else null }
            if (before != null && timestamp <= before) return false
            sql.execSQL(
                """INSERT OR REPLACE INTO screenshot_lock_reports (peer_aci, device_id, locked, updated_at)
                    VALUES (?, ?, ?, ?)""",
                arrayOf<Any?>(peerAci, deviceId, if (locked) 1 else 0, timestamp),
            )
            sql.setTransactionSuccessful()
            return true
        } finally {
            sql.endTransaction()
            changed()
        }
    }

    override fun peerReportsLocked(peerAci: String): Boolean = sql
        .query(
            "SELECT 1 FROM screenshot_lock_reports WHERE peer_aci = ? AND locked = 1 LIMIT 1",
            arrayOf<Any?>(peerAci),
        ).use { it.moveToFirst() }

    override fun lastSentLock(peerAci: String): Boolean? = sql
        .query("SELECT locked FROM screenshot_lock_sent WHERE peer_aci = ?", arrayOf<Any?>(peerAci))
        .use { if (it.moveToFirst()) it.getInt(0) != 0 else null }

    override fun recordSentLock(
        peerAci: String,
        locked: Boolean,
    ) {
        sql.execSQL(
            "INSERT OR REPLACE INTO screenshot_lock_sent (peer_aci, locked) VALUES (?, ?)",
            arrayOf<Any?>(peerAci, if (locked) 1 else 0),
        )
        changed()
    }

    /** The peers whose requirement of this account is on (the chat list's locked rows start from these). */
    internal fun requiredPeersNow(): Set<String> = sql
        .query(
            "SELECT peer_aci FROM screenshot_requirements WHERE direction = ? AND required = 1",
            arrayOf<Any?>(RequirementDirection.Theirs.sql),
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    /**
     * Every peer with screenshot-privacy history: a stored requirement (either direction) or a lock state this device
     * sent. The background sweep re-evaluates exactly these — a chat with none has nothing to correct.
     */
    internal fun historyPeersNow(): Set<String> = sql
        .query(
            "SELECT peer_aci FROM screenshot_requirements UNION SELECT peer_aci FROM screenshot_lock_sent",
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    /** Whether this account requires [peerAci]'s devices to block screenshots, re-read on every change. */
    fun mineFlow(peerAci: String): Flow<Boolean> = onChange { mine(peerAci) }

    /** Whether [peerAci] requires this account's devices to block screenshots, re-read on every change. */
    fun theirsFlow(peerAci: String): Flow<Boolean> = onChange { theirs(peerAci) }

    /** Whether any of [peerAci]'s devices last reported locked, re-read on every change. */
    fun peerReportsLockedFlow(peerAci: String): Flow<Boolean> = onChange { peerReportsLocked(peerAci) }

    /** Every peer whose requirement of this account is on, re-read on every change. */
    val requiredPeers: Flow<Set<String>> = onChange { requiredPeersNow() }

    private fun <T> onChange(read: () -> T): Flow<T> = version
        .map { withContext(MsgrDb.dispatcher) { read() } }
        .distinctUntilChanged()
}
