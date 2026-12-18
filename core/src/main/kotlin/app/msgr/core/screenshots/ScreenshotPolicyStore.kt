package app.msgr.core.screenshots

/** Whose requirement of whom a stored screenshot requirement is (MSGR-33.9-ANDROID). */
enum class RequirementDirection(
    val sql: String,
) {
    /** THIS account requires the peer's devices to block screenshots. */
    Mine("mine"),

    /** The peer requires THIS account's devices to block screenshots. */
    Theirs("theirs"),
}

/** What [ScreenshotPolicyStore.applyRequirement] did with a screenshotPolicy document. */
enum class RequirementApplied {
    /** The document was newest and the stored requirement now reads differently: a system row is due. */
    Changed,

    /** The document was newest but the requirement reads the same (or a first `false`): no row. */
    Unchanged,

    /** The document is not newer than the one stored: nothing changed, not even its timestamp. */
    Stale,
}

/** A stored requirement and when the document that set it was sent (ms). */
data class StoredRequirement(
    val required: Boolean,
    val updatedAt: Long,
)

/**
 * The screenshot-privacy state of every direct chat (MSGR-33.9-ANDROID; docs/content-schema.md "Screenshot privacy"):
 * both people's requirements (newest document by timestamp wins, per chat and per direction — each person controls
 * only their own), the lock state each of the peer's devices last reported, and the lock state THIS device last sent
 * the peer. Plain values, no content: msgr.db's ScreenshotPolicyDao implements it over SQLCipher and
 * [InMemoryScreenshotPolicyStore] backs the unit tests, held equal by ScreenshotPolicyStoreContractTest.
 *
 * Blocking and not required to be thread-safe beyond each single call: callers serialize.
 */
interface ScreenshotPolicyStore {
    /**
     * Applies a screenshotPolicy document of [required] sent at [timestamp] to [direction] of [peerAci]'s chat.
     * Strictly newest wins: a [timestamp] equal to or older than the stored one is [RequirementApplied.Stale] and
     * changes nothing. A newer one is stored whether or not the value changed ([RequirementApplied.Changed] only when
     * it did — a chat with nothing stored reads "not required").
     */
    fun applyRequirement(
        peerAci: String,
        direction: RequirementDirection,
        required: Boolean,
        timestamp: Long,
    ): RequirementApplied

    /** The stored requirement of [direction] in [peerAci]'s chat, or null when nothing was ever stored. */
    fun requirement(
        peerAci: String,
        direction: RequirementDirection,
    ): StoredRequirement?

    /**
     * Records that device [deviceId] of [peerAci] reported [locked] at [timestamp]; newest per device wins. True when
     * the report was newer than that device's last (and so stored); an equal or older one changes nothing.
     */
    fun applyLockReport(
        peerAci: String,
        deviceId: Int,
        locked: Boolean,
        timestamp: Long,
    ): Boolean

    /** True while ANY of [peerAci]'s devices last reported locked. */
    fun peerReportsLocked(peerAci: String): Boolean

    /** The lock state this device last SENT [peerAci], or null when it never sent one. */
    fun lastSentLock(peerAci: String): Boolean?

    /** Records that [locked] was sent to [peerAci] (call it only after the send succeeded). */
    fun recordSentLock(
        peerAci: String,
        locked: Boolean,
    )

    /** True when this account requires [peerAci]'s devices to block screenshots. */
    fun mine(peerAci: String): Boolean = requirement(peerAci, RequirementDirection.Mine)?.required ?: false

    /** True when [peerAci] requires this account's devices to block screenshots. */
    fun theirs(peerAci: String): Boolean = requirement(peerAci, RequirementDirection.Theirs)?.required ?: false
}

/** The seam over [ScreenshotPolicyStore] for tests and pure JVM wiring: maps in memory, nothing persisted. */
class InMemoryScreenshotPolicyStore : ScreenshotPolicyStore {
    private val requirements = mutableMapOf<Pair<String, RequirementDirection>, StoredRequirement>()
    private val reports = mutableMapOf<Pair<String, Int>, Pair<Boolean, Long>>()
    private val sent = mutableMapOf<String, Boolean>()

    override fun applyRequirement(
        peerAci: String,
        direction: RequirementDirection,
        required: Boolean,
        timestamp: Long,
    ): RequirementApplied {
        val key = peerAci to direction
        val before = requirements[key]
        if (before != null && timestamp <= before.updatedAt) return RequirementApplied.Stale
        requirements[key] = StoredRequirement(required, timestamp)
        val changed = (before?.required ?: false) != required
        return if (changed) RequirementApplied.Changed else RequirementApplied.Unchanged
    }

    override fun requirement(
        peerAci: String,
        direction: RequirementDirection,
    ): StoredRequirement? = requirements[peerAci to direction]

    override fun applyLockReport(
        peerAci: String,
        deviceId: Int,
        locked: Boolean,
        timestamp: Long,
    ): Boolean {
        val key = peerAci to deviceId
        val before = reports[key]
        if (before != null && timestamp <= before.second) return false
        reports[key] = locked to timestamp
        return true
    }

    override fun peerReportsLocked(peerAci: String): Boolean {
        val ofPeer = reports.filterKeys { (aci, _) -> aci == peerAci }
        return ofPeer.values.any { (locked, _) -> locked }
    }

    override fun lastSentLock(peerAci: String): Boolean? = sent[peerAci]

    override fun recordSentLock(
        peerAci: String,
        locked: Boolean,
    ) {
        sent[peerAci] = locked
    }
}
