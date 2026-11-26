package app.msgr.core.stories

/** Stable local identity, independent of the viewed flag and a row's current section. */
data class StoryIdentity(val authorAci: String, val timestamp: Long)

/** The selected live story and its zero-based position within the captured row. */
data class StorySelection(
    val row: StoryRow,
    val story: StoredStory,
    val index: Int,
    val count: Int,
) {
    val identity: StoryIdentity get() = story.identity()

    override fun toString(): String = "StorySelection(index=$index, count=$count)"
}

/** Explicit dismissal must never be interpreted as natural playback completion. */
enum class StoryViewerEnd {
    Exhausted,
    Expired,
    Dismissed,
}

/**
 * JVM-only traversal. Capture tab order before viewed writes move rows between sections. Incoming stories never
 * extend an open session. Call on one thread; run [shown] on the store's dispatcher.
 */
class StoryViewer(
    sections: StorySections,
    stories: List<StoredStory>,
    rowId: String,
    now: Long,
) {
    private val rows = sections.fresh + sections.viewed
    private val captured = stories.groupBy { it.owner() }.let { byOwner ->
        rows.map { row -> byOwner[row.owner].orEmpty().sortedWith(STORY_ORDER) }
    }
    private var live = stories.associateBy { it.identity() }
    private var rowIndex = rows.indexOfFirst { it.owner.key() == rowId }
    private var selected: StoryIdentity? = null
    private var now = now

    /** Terminal once set, including when the entry row is missing or expired. */
    var end: StoryViewerEnd? = null
        private set

    /** Position/count exclude expired or removed stories. */
    val selection: StorySelection?
        get() {
            if (end != null) return null
            val stories = liveRow(rowIndex)
            val index = stories.indexOfFirst { it.identity() == selected }
            return stories.getOrNull(index)?.let { StorySelection(rows[rowIndex], it, index, stories.size) }
        }

    init {
        if (rowIndex < 0 || liveRow(rowIndex).isEmpty()) end = StoryViewerEnd.Expired else enterRow(rowIndex)
    }

    /** Reconcile DAO emissions without recapturing order or restarting playback. */
    fun update(stories: List<StoredStory>, now: Long) {
        live = stories.associateBy { it.identity() }
        expire(now)
    }

    /** Wall-clock expiry continues during pause, hold and reduced motion. */
    fun expire(now: Long) {
        this.now = now
        if (end != null || selection != null) return
        val oldIndex = captured.getOrNull(rowIndex)?.indexOfFirst { it.identity() == selected } ?: -1
        val next = captured.getOrNull(rowIndex).orEmpty().drop(oldIndex + 1).firstOrNull { isLive(it.identity()) }
        if (next != null) selected = next.identity() else nextRow(StoryViewerEnd.Expired)
    }

    /** Tap/right accessibility action or natural end advances once. */
    fun next() {
        val current = selection ?: return
        val next = liveRow(rowIndex).getOrNull(current.index + 1)
        if (next != null) selected = next.identity() else nextRow(StoryViewerEnd.Exhausted)
    }

    /** At the first story, previous stays put; at another row's beginning it returns to the preceding row's end. */
    fun previous() {
        val current = selection ?: return
        val previous = liveRow(rowIndex).getOrNull(current.index - 1)
        if (previous != null) {
            selected = previous.identity()
        } else {
            val previousRow = (rowIndex - 1 downTo 0).firstOrNull { liveRow(it).isNotEmpty() }
            if (previousRow != null) {
                rowIndex = previousRow
                selected = liveRow(rowIndex).last().identity()
            }
        }
    }

    /** Close, Back, swipe and Go to chat stop the session without showing another story. */
    fun dismiss() {
        if (end == null) end = StoryViewerEnd.Dismissed
    }

    private fun nextRow(reason: StoryViewerEnd) {
        val next = (rowIndex + 1 until rows.size).firstOrNull { liveRow(it).isNotEmpty() }
        if (next == null) end = reason else enterRow(next)
    }

    private fun enterRow(index: Int) {
        rowIndex = index
        val stories = liveRow(index)
        selected = (stories.firstOrNull { !it.viewed } ?: stories.first()).identity()
    }

    private fun isLive(identity: StoryIdentity): Boolean = live[identity]?.let { StoryRules.isLive(it, now) } == true

    private fun liveRow(index: Int): List<StoredStory> = captured.getOrNull(index).orEmpty()
        .mapNotNull { live[it.identity()] }.filter { StoryRules.isLive(it, now) }

    companion object {
        private val STORY_ORDER = compareBy<StoredStory> { it.timestamp }.thenBy { it.authorAci }

        /** The whole viewing side effect: no messaging or transport collaborator exists at this boundary. */
        fun shown(store: StoryStore, identity: StoryIdentity) = store.markViewed(identity.authorAci, identity.timestamp)
    }
}

/** The key used by the tab's row and the encoded viewer route. */
fun StoryOwner.key(): String = when (this) {
    is StoryOwner.Person -> aci
    is StoryOwner.Group -> groupId
}

private fun StoredStory.identity(): StoryIdentity = StoryIdentity(authorAci, timestamp)

private fun StoredStory.owner(): StoryOwner = groupId?.let { StoryOwner.Group(it) } ?: StoryOwner.Person(authorAci)
