package app.msgr.android.ui.stories

import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryOwner
import app.msgr.core.stories.StoryRules

/** One story's identity in the stories table: (author, timestamp). */
data class StoryKey(
    val authorAci: String,
    val timestamp: Long,
) {
    override fun toString(): String = "StoryKey(timestamp=$timestamp)"

    /** Builders. */
    companion object {
        /** [story]'s key. */
        fun of(story: StoredStory): StoryKey = StoryKey(story.authorAci, story.timestamp)
    }
}

/**
 * One row the viewer walks (MSGR-23.11-ANDROID): the Stories tab row [key] (the person's aci or the group id, the
 * tab's StoryRowUi.key), its [owner] and [title], and its live [stories] oldest first — "1 of n" is the oldest.
 */
data class ViewerRow(
    val key: String,
    val owner: StoryOwner,
    val title: String,
    val stories: List<StoredStory>,
) {
    override fun toString(): String = "ViewerRow(count=${stories.size})"
}

/** Where the viewer is: row [rowKey], story [story]. */
data class ViewerPlace(
    val rowKey: String,
    val story: StoryKey,
)

/**
 * The viewer's state: the row [order] cut when it opened (the tab's fresh-then-viewed order at that moment, so a row
 * moving to Viewed while it plays does not reorder the walk), the current [place] (null = closed), how long the
 * current story has played ([elapsedMs]), and the two distinct stops — the Pause button ([pausedByButton]) and a press
 * held on the stage ([held]).
 */
data class ViewerState(
    val order: List<String> = emptyList(),
    val place: ViewerPlace? = null,
    val elapsedMs: Long = 0,
    val pausedByButton: Boolean = false,
    val held: Boolean = false,
) {
    /** True once nothing is left to show: the route pops back to the Stories tab. */
    val closed: Boolean get() = place == null
}

/**
 * The story viewer's pure rules (MSGR-23.11-ANDROID, design/msgr/StoryViewer.dc.html): the rows and their order, the
 * story a row opens at, timer-driven advance, tap/action navigation, the expiry re-cut, and the progress fill. No
 * Android import, so every rule is a JVM unit test (StoryViewerRulesTest), like TypingMotion and NewMessages.
 */
// detekt TooManyFunctions: one pure rule per viewer behaviour, kept together so the route and its test read one object.
// ReturnCount: next/previous/recut are guard-clause sequences, each early return one place the walk can land.
@Suppress("TooManyFunctions", "ReturnCount")
object StoryViewerRules {
    /** A text or photo story plays this long; a story whose media failed shows its note this long, then moves on. */
    const val STORY_MS = 5_000L

    /** With the animator duration scale at 0 the current bar is drawn this full and never moves. */
    const val REDUCED_FILL = 0.5f

    /**
     * [stories] at [now] as the viewer's rows, in the Stories tab's order (StoryFormat.sections: New then Viewed, each
     * newest first), every expired story left out, each row's stories oldest first.
     */
    fun rows(
        stories: List<StoredStory>,
        now: Long,
        personTitle: (aci: String) -> String,
        groupTitle: (groupId: String) -> String,
    ): List<ViewerRow> {
        val sections = StoryFormat.sections(stories, now, personTitle, groupTitle)
        val live = stories.filter { StoryRules.isLive(it, now) }.sortedBy { it.timestamp }
        return (sections.fresh + sections.viewed).map { row ->
            ViewerRow(
                key = key(row.owner),
                owner = row.owner,
                title = row.title,
                stories = live.filter { owner(it) == row.owner },
            )
        }
    }

    /** A row's key: the person's aci or the group id (the Stories tab's StoryRowUi.key, the route's rowId). */
    fun key(owner: StoryOwner): String = when (owner) {
        is StoryOwner.Person -> owner.aci
        is StoryOwner.Group -> owner.groupId
    }

    private fun owner(story: StoredStory): StoryOwner = story.groupId?.let { StoryOwner.Group(it) }
        ?: StoryOwner.Person(story.authorAci)

    /** Opens row [rowKey]: at its first unviewed story, else its first; closed when the row is not among [rows]. */
    fun open(
        rows: List<ViewerRow>,
        rowKey: String,
    ): ViewerState {
        val order = rows.map { it.key }
        val row = rows.firstOrNull { it.key == rowKey } ?: return ViewerState(order)
        return ViewerState(order = order, place = start(row))
    }

    /** Where [row] starts: its first unviewed story, else its first (null for a row with no live story). */
    fun start(row: ViewerRow): ViewerPlace? {
        val story = row.stories.firstOrNull { !it.viewed } ?: row.stories.firstOrNull() ?: return null
        return ViewerPlace(row.key, StoryKey.of(story))
    }

    private fun last(row: ViewerRow): ViewerPlace? = row.stories.lastOrNull()?.let {
        ViewerPlace(row.key, StoryKey.of(it))
    }

    /** The current story, or null when closed or the story is no longer live. */
    fun current(
        state: ViewerState,
        rows: List<ViewerRow>,
    ): StoredStory? {
        val place = state.place ?: return null
        return rows.firstOrNull { it.key == place.rowKey }?.stories?.firstOrNull { StoryKey.of(it) == place.story }
    }

    /** The current row, or null when closed or the row has no live story left. */
    fun currentRow(
        state: ViewerState,
        rows: List<ViewerRow>,
    ): ViewerRow? = state.place?.let { place -> rows.firstOrNull { it.key == place.rowKey } }

    /** "<i> of <n>" as (i, n), 1-based, of the current story in its row; null when there is none. */
    fun position(
        state: ViewerState,
        rows: List<ViewerRow>,
    ): Pair<Int, Int>? {
        val row = currentRow(state, rows) ?: return null
        val index = row.stories.indexOfFirst { StoryKey.of(it) == state.place?.story }
        return if (index < 0) null else (index + 1) to row.stories.size
    }

    /** The next story: the row's next, else the next row in [ViewerState.order] that has one, else closed. */
    fun next(
        state: ViewerState,
        rows: List<ViewerRow>,
    ): ViewerState {
        val place = state.place ?: return state
        val row = rows.firstOrNull { it.key == place.rowKey }
        val index = row?.stories?.indexOfFirst { StoryKey.of(it) == place.story } ?: -1
        val following = if (row != null && index >= 0) row.stories.getOrNull(index + 1) else null
        if (following != null) return moved(state, ViewerPlace(place.rowKey, StoryKey.of(following)))
        return moved(state, nextRow(state, rows, place.rowKey))
    }

    /** The previous story: the row's previous, else the previous row's last; the first story overall restarts. */
    fun previous(
        state: ViewerState,
        rows: List<ViewerRow>,
    ): ViewerState {
        val place = state.place ?: return state
        val row = rows.firstOrNull { it.key == place.rowKey } ?: return state
        val index = row.stories.indexOfFirst { StoryKey.of(it) == place.story }
        if (index > 0) return moved(state, ViewerPlace(row.key, StoryKey.of(row.stories[index - 1])))
        val earlier =
            state.order
                .take(state.order.indexOf(row.key).coerceAtLeast(0))
                .asReversed()
                .firstNotNullOfOrNull { key -> rows.firstOrNull { it.key == key }?.let(::last) }
        return if (earlier == null) state.copy(elapsedMs = 0) else moved(state, earlier)
    }

    /**
     * Re-cuts the place against [rows] (cut again at a later now, or after a deletion): when the current story is no
     * longer live it is skipped — the row's next live story after it, else the next row's start, else closed. A story
     * still live keeps its place and its elapsed time.
     */
    fun recut(
        state: ViewerState,
        rows: List<ViewerRow>,
    ): ViewerState {
        val place = state.place ?: return state
        if (current(state, rows) != null) return state
        val after =
            rows.firstOrNull { it.key == place.rowKey }?.stories?.firstOrNull { it.timestamp > place.story.timestamp }
        if (after != null) return moved(state, ViewerPlace(place.rowKey, StoryKey.of(after)))
        return moved(state, nextRow(state, rows, place.rowKey))
    }

    /** True while the timer runs: neither stop is on and motion is allowed (scale 0 never auto-advances). */
    fun playing(
        state: ViewerState,
        motionEnabled: Boolean,
    ): Boolean = motionEnabled && !state.pausedByButton && !state.held && !state.closed

    /**
     * [dtMs] of frame time on the current story, whose length is [durationMs] (null while its media is still loading,
     * which never advances): the timer adds it while [playing], and moves on ([next]) once the story has played out.
     */
    fun tick(
        state: ViewerState,
        rows: List<ViewerRow>,
        dtMs: Long,
        durationMs: Long?,
        motionEnabled: Boolean,
    ): ViewerState {
        if (durationMs == null || !playing(state, motionEnabled)) return state
        val elapsed = state.elapsedMs + dtMs.coerceAtLeast(0)
        return if (elapsed >= durationMs) next(state, rows) else state.copy(elapsedMs = elapsed)
    }

    /**
     * How long a story plays: [STORY_MS] for text and photo, the video's own [videoDurationMs] (null until the player
     * knows it), and [STORY_MS] for a story whose media failed to load.
     */
    fun durationMs(
        story: StoredStory,
        failed: Boolean,
        videoDurationMs: Long?,
    ): Long? = when {
        failed -> STORY_MS
        isVideo(story) -> videoDurationMs?.takeIf { it > 0 }
        else -> STORY_MS
    }

    /** True for a story whose attachment is a video. */
    fun isVideo(story: StoredStory): Boolean = story.attachment?.contentType?.lowercase()?.startsWith("video/") == true

    /** The current bar's fill, 0..1: linear over [durationMs]; [REDUCED_FILL] when motion is off. */
    fun fill(
        state: ViewerState,
        durationMs: Long?,
        motionEnabled: Boolean,
    ): Float = when {
        !motionEnabled -> REDUCED_FILL
        durationMs == null || durationMs <= 0 -> 0f
        else -> (state.elapsedMs.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /** The story [after] shows that [before] did not (the one to mark viewed), or null. */
    fun newlyShown(
        before: ViewerState,
        after: ViewerState,
    ): StoryKey? {
        val shown = after.place ?: return null
        return if (shown == before.place) null else shown.story
    }

    private fun nextRow(
        state: ViewerState,
        rows: List<ViewerRow>,
        fromKey: String,
    ): ViewerPlace? {
        val from = state.order.indexOf(fromKey)
        return state.order
            .drop(from + 1)
            .firstNotNullOfOrNull { key -> rows.firstOrNull { it.key == key }?.let(::start) }
    }

    private fun moved(
        state: ViewerState,
        place: ViewerPlace?,
    ): ViewerState = state.copy(place = place, elapsedMs = 0, held = false)
}

/**
 * The viewer's state holder (MSGR-23.11-ANDROID): applies [StoryViewerRules] and marks every story it lands on viewed
 * through [markViewed] — LOCAL only (the route's StoryDao.markViewed hop); it holds no transport, so viewing can send
 * nothing to the author. Plain Kotlin, so StoryViewerViewedTest drives it over InMemoryStoryStore.
 */
class StoryViewerSession(
    private val markViewed: (authorAci: String, timestamp: Long) -> Unit,
) {
    /** The current state; the route mirrors it into Compose state after every call. */
    var state: ViewerState = ViewerState()
        private set

    /** Opens row [rowKey] of [rows]. */
    fun open(
        rows: List<ViewerRow>,
        rowKey: String,
    ): ViewerState = apply(StoryViewerRules.open(rows, rowKey))

    /** The next story (tap on the right two thirds, "Next story"). */
    fun next(rows: List<ViewerRow>): ViewerState = apply(StoryViewerRules.next(state, rows))

    /** The previous story (tap on the left third, "Previous story"). */
    fun previous(rows: List<ViewerRow>): ViewerState = apply(StoryViewerRules.previous(state, rows))

    /** [rows] were cut again (a later now, a deletion): an expired current story is skipped. */
    fun recut(rows: List<ViewerRow>): ViewerState = apply(StoryViewerRules.recut(state, rows))

    /** A frame of [dtMs]; see [StoryViewerRules.tick]. */
    fun tick(
        rows: List<ViewerRow>,
        dtMs: Long,
        durationMs: Long?,
        motionEnabled: Boolean,
    ): ViewerState = apply(StoryViewerRules.tick(state, rows, dtMs, durationMs, motionEnabled))

    /** The Pause / Play button. */
    fun togglePause(): ViewerState = apply(state.copy(pausedByButton = !state.pausedByButton))

    /** A press held on the stage ([held] true) or released. */
    fun hold(held: Boolean): ViewerState = apply(state.copy(held = held))

    /** Close, a swipe down: nothing is left to show. */
    fun close(): ViewerState = apply(state.copy(place = null))

    private fun apply(next: ViewerState): ViewerState {
        StoryViewerRules.newlyShown(state, next)?.let { markViewed(it.authorAci, it.timestamp) }
        state = next
        return next
    }
}
