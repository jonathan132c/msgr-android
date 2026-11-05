package app.msgr.core.profile

/**
 * One peer's last nickname change (MSGR-18.4-ANDROID): the [nickname] ("" once removed) and when it changed
 * ([updatedAt], ms) — kept after a removal too, so an older change that arrives later never brings a removed nickname
 * back. toString prints flags only.
 */
data class StoredNickname(
    val nickname: String,
    val updatedAt: Long,
) {
    /** The nickname to show, or null when it was removed. */
    val shown: String? get() = nickname.takeIf { it.isNotEmpty() }

    override fun toString(): String = "StoredNickname(updatedAt=$updatedAt, removed=${nickname.isEmpty()})"
}

/**
 * The private nicknames this account gave its contacts (MSGR-18.4-ANDROID), keyed by the peer's aci, with the time of
 * each last change: a blocking seam so the newest-wins rule unit-tests on the JVM ([InMemoryNicknameStore]) while :app
 * keeps the rows in SQLCipher (SqlNicknameStore, msgr.db's `nicknames` table). Callers run it off the main thread.
 *
 * The one write rule, the same for a local save and an incoming `nicknameSync`: [apply] keeps the change with the
 * NEWEST timestamp per peer; a change whose timestamp is equal to or older than the stored one is ignored.
 */
interface NicknameStore {
    /** [peerAci]'s last change, or null when this account never gave them a nickname. */
    fun nickname(peerAci: String): StoredNickname?

    /**
     * Records [nickname] ("" removes it) for [peerAci] as changed at [timestamp] when that is newer than the stored
     * change; true when it was recorded, false when an equal or newer change is already stored.
     */
    fun apply(
        peerAci: String,
        nickname: String,
        timestamp: Long,
    ): Boolean
}

/** [NicknameStore] in memory: the JVM tests' store, and the shape the SQLCipher one must match. */
class InMemoryNicknameStore : NicknameStore {
    private val rows = linkedMapOf<String, StoredNickname>()

    override fun nickname(peerAci: String): StoredNickname? = synchronized(rows) { rows[peerAci] }

    override fun apply(
        peerAci: String,
        nickname: String,
        timestamp: Long,
    ): Boolean = synchronized(rows) {
        val stored = rows[peerAci]
        if (stored != null && timestamp <= stored.updatedAt) return false
        rows[peerAci] = StoredNickname(nickname, timestamp)
        true
    }
}
