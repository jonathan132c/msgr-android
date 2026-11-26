package app.msgr.core.stories

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.content.StoryText

/**
 * One row of msgr.db's stories table (migration 0018, MSGR-23.2-ANDROID): a received story, keyed by
 * ([authorAci], [timestamp]). An attachment story keeps its pointer only — the viewer downloads it. Plain data so the
 * Stories tab's rules ([StoryFormat]) and expiry ([StoryExpiry]) unit-test on the JVM.
 *
 * toString prints ids and flags only: the text, caption, link and pointer are content.
 */
data class StoredStory(
    val authorAci: String,
    val timestamp: Long,
    val groupId: String? = null,
    val text: StoryText? = null,
    val attachment: AttachmentPointer? = null,
    val caption: String? = null,
    val linkUrl: String? = null,
    val receivedAt: Long,
    val expiresAt: Long = StoryRules.expiresAt(timestamp, receivedAt),
    val viewed: Boolean = false,
) {
    override fun toString(): String = "StoredStory(timestamp=$timestamp, viewed=$viewed, group=${groupId != null})"

    /** Builders from a received document. */
    companion object {
        /** [story] from [authorAci] received at [receivedAt], unviewed, expiring by [StoryRules.expiresAt]. */
        fun of(
            authorAci: String,
            story: Content.Story,
            receivedAt: Long,
        ): StoredStory = StoredStory(
            authorAci = authorAci,
            timestamp = story.timestamp,
            groupId = story.groupId?.lowercase(),
            text = story.text,
            attachment = story.attachment,
            caption = story.caption,
            linkUrl = story.linkUrl,
            receivedAt = receivedAt,
        )
    }
}

/** The ONE story lifetime rule (MSGR-23.2-ANDROID; the spec's `story` row). */
object StoryRules {
    /** How long a story lives: 24 h. */
    const val LIFETIME_MS = 24L * 60 * 60 * 1000

    /**
     * When a story posted at [timestamp] and received at [receivedAt] is deleted: min(timestamp, received) + 24 h.
     * A backdated timestamp shortens its life; a future-dated one is clamped to the arrival.
     */
    fun expiresAt(
        timestamp: Long,
        receivedAt: Long,
    ): Long = minOf(timestamp, receivedAt) + LIFETIME_MS

    /** True while [story] may render at [now]: it is gone AT its expiresAt, kept one millisecond before. */
    fun isLive(
        story: StoredStory,
        now: Long,
    ): Boolean = now < story.expiresAt
}

/**
 * The stories seam (MSGR-23.2-ANDROID): msgr.db's stories table. [InMemoryStoryStore] backs the :core tests; :app's
 * StoryDao implements it over SQLCipher, and the shared StoryStoreContractTest holds the two together.
 *
 * Blocking; callers serialize (:app runs every call on msgr.db's single-writer dispatcher).
 */
interface StoryStore {
    /** Stores [story]; false (and nothing changes) when one with the same (author_aci, timestamp) is stored. */
    fun insert(story: StoredStory): Boolean

    /** Every stored story, expired ones included, newest timestamp first. */
    fun all(): List<StoredStory>

    /** The one story ([authorAci], [timestamp]), or null when none is stored: a keyed read, never a table scan. */
    fun find(
        authorAci: String,
        timestamp: Long,
    ): StoredStory?

    /** Local-only viewed state: StoryViewer (MSGR-23.11) calls it; no receipt or other envelope is produced. */
    fun markViewed(
        authorAci: String,
        timestamp: Long,
    )

    /** Deletes every story whose expiresAt is at or before [now], returning them (their files are swept next). */
    fun deleteExpired(now: Long): List<StoredStory>

    /** Deletes every story (Privacy's Stories switch turned off), returning them. */
    fun deleteAll(): List<StoredStory>

    /**
     * Deletes the one story ([authorAci], [timestamp]); false when none is stored. MSGR-11.156-ANDROID: the receive
     * gate takes back a story it stored just as the Stories switch turned off.
     */
    fun delete(
        authorAci: String,
        timestamp: Long,
    ): Boolean

    /** The soonest expiresAt of any stored story, or null when none is stored. */
    fun nextExpiry(): Long?
}

/** [StoryStore] in memory, for the :core tests. Synchronized. */
class InMemoryStoryStore : StoryStore {
    private val rows = LinkedHashMap<Pair<String, Long>, StoredStory>()

    @Synchronized
    override fun insert(story: StoredStory): Boolean {
        val key = story.authorAci to story.timestamp
        if (key in rows) return false
        rows[key] = story
        return true
    }

    @Synchronized
    override fun all(): List<StoredStory> = rows.values.sortedByDescending { it.timestamp }

    @Synchronized
    override fun find(
        authorAci: String,
        timestamp: Long,
    ): StoredStory? = rows[authorAci to timestamp]

    @Synchronized
    override fun markViewed(
        authorAci: String,
        timestamp: Long,
    ) {
        val key = authorAci to timestamp
        rows[key]?.let { rows[key] = it.copy(viewed = true) }
    }

    @Synchronized
    override fun deleteExpired(now: Long): List<StoredStory> {
        val gone = rows.values.filter { !StoryRules.isLive(it, now) }
        gone.forEach { rows.remove(it.authorAci to it.timestamp) }
        return gone
    }

    @Synchronized
    override fun deleteAll(): List<StoredStory> {
        val gone = rows.values.toList()
        rows.clear()
        return gone
    }

    @Synchronized
    override fun delete(
        authorAci: String,
        timestamp: Long,
    ): Boolean = rows.remove(authorAci to timestamp) != null

    @Synchronized
    override fun nextExpiry(): Long? = rows.values.minOfOrNull { it.expiresAt }
}
