package app.msgr.android.ui.stories

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryOwner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.11-ANDROID: the story viewer's pure rules — the tab's row order, where a row opens, timer advance and its
 * durations, the two stops (Pause button, press held) as distinct from the timer, row-to-row and close, the expiry
 * re-cut, and the reduced-motion half fill.
 */
class StoryViewerRulesTest {
    private val conversations =
        listOf(
            ConversationRow(id = "c-mara", kind = ConversationKind.Direct, peerAci = MARA, title = "Mara Okafor"),
            ConversationRow(id = TENANTS, kind = ConversationKind.Group, title = "Tenants Union"),
        )

    /** Mara's three (4 h, 2 h, 0 h ago; the first viewed), Tenants Union's one (1 h ago). */
    private fun fixture(firstViewed: Boolean = true): List<StoredStory> = listOf(
        story(MARA, 4, viewed = firstViewed),
        story(MARA, 2),
        story(MARA, 0),
        story(JONAS, 1, group = TENANTS),
    )

    private fun rows(
        stories: List<StoredStory> = fixture(),
        now: Long = NOW,
    ) = viewerRows(stories, conversations, now)

    @Test
    fun `rows follow the tab's order and hold each row's live stories oldest first`() {
        val rows = rows()

        assertEquals(listOf(MARA, TENANTS), rows.map { it.key }, "row order (Mara's newest is newer)")
        assertEquals(listOf(4L, 2L, 0L), rows[0].stories.map { (NOW - it.timestamp) / HOUR }, "Mara oldest first")
        assertEquals("Mara Okafor", rows[0].title, "Mara's title")
        assertEquals(StoryOwner.Group(TENANTS), rows[1].owner, "the group row")
    }

    @Test
    fun `a viewed row is walked after the fresh ones, as the tab draws them`() {
        val stories = fixture().map { if (it.groupId == null) it.copy(viewed = true) else it }

        assertEquals(listOf(TENANTS, MARA), rows(stories).map { it.key }, "New before Viewed")
    }

    @Test
    fun `a row opens at its first unviewed story, else at its first`() {
        val atSecond = StoryViewerRules.open(rows(), MARA)
        assertEquals(2 to 3, StoryViewerRules.position(atSecond, rows()), "first viewed, second not")

        val allViewed = fixture().map { it.copy(viewed = true) }
        val atFirst = StoryViewerRules.open(rows(allViewed), MARA)
        assertEquals(1 to 3, StoryViewerRules.position(atFirst, rows(allViewed)), "all viewed")

        assertTrue(StoryViewerRules.open(rows(), "nobody").closed, "an unknown row opens nothing")
    }

    @Test
    fun `a text story advances after exactly 5 s of play and not a millisecond before`() {
        val rows = rows()
        var state = StoryViewerRules.open(rows, MARA)

        state = StoryViewerRules.tick(state, rows, 4_999, StoryViewerRules.STORY_MS, motionEnabled = true)
        assertEquals(2 to 3, StoryViewerRules.position(state, rows), "at 4,999 ms")
        state = StoryViewerRules.tick(state, rows, 1, StoryViewerRules.STORY_MS, motionEnabled = true)
        assertEquals(3 to 3, StoryViewerRules.position(state, rows), "at 5,000 ms")
        assertEquals(0L, state.elapsedMs, "the next story starts from 0")
    }

    @Test
    fun `after a row's last story the next row opens, and after the last row the viewer closes`() {
        val rows = rows()
        var state = StoryViewerRules.open(rows, MARA)
        state = StoryViewerRules.next(StoryViewerRules.next(state, rows), rows)

        assertEquals(TENANTS, state.place?.rowKey, "Tenants Union after Mara's last")
        assertEquals(1 to 1, StoryViewerRules.position(state, rows), "its first story")
        assertTrue(StoryViewerRules.next(state, rows).closed, "closed after the last row")
    }

    @Test
    fun `the walk keeps the order cut at open when a row moves to Viewed`() {
        val opened = StoryViewerRules.open(rows(), MARA)
        // Mara's row is now all viewed: the tab would draw it after Tenants Union.
        val later = rows(fixture().map { if (it.groupId == null) it.copy(viewed = true) else it })
        val atLast = StoryViewerRules.next(opened, later)

        assertEquals(TENANTS, StoryViewerRules.next(atLast, later).place?.rowKey, "still Mara then Tenants Union")
    }

    @Test
    fun `previous steps back in the row, then to the previous row's last, and restarts the very first`() {
        val rows = rows()
        val atSecond = StoryViewerRules.open(rows, MARA)
        assertEquals(1 to 3, StoryViewerRules.position(StoryViewerRules.previous(atSecond, rows), rows), "back")

        val tenants = StoryViewerRules.open(rows, TENANTS).copy(order = listOf(MARA, TENANTS))
        val back = StoryViewerRules.previous(tenants, rows)
        assertEquals(MARA to (3 to 3), back.place?.rowKey to StoryViewerRules.position(back, rows), "previous row")

        val first = StoryViewerRules.previous(atSecond, rows).copy(elapsedMs = 1_200)
        val restarted = StoryViewerRules.previous(first, rows)
        assertEquals(first.place, restarted.place, "the first story stays")
        assertEquals(0L, restarted.elapsedMs, "and restarts")
    }

    @Test
    fun `the Pause button and a held press each stop the timer, unlike the timer itself`() {
        val rows = rows()
        val open = StoryViewerRules.open(rows, MARA)
        val paused = open.copy(pausedByButton = true)
        val held = open.copy(held = true)

        assertEquals(paused, StoryViewerRules.tick(paused, rows, 3_000, StoryViewerRules.STORY_MS, true), "paused")
        assertEquals(held, StoryViewerRules.tick(held, rows, 3_000, StoryViewerRules.STORY_MS, true), "held")
        assertEquals(3_000L, StoryViewerRules.tick(open, rows, 3_000, StoryViewerRules.STORY_MS, true).elapsedMs)
        assertFalse(StoryViewerRules.playing(paused, true), "paused plays")
        assertFalse(StoryViewerRules.playing(held, true), "held plays")
    }

    @Test
    fun `with motion off nothing advances and the current bar reads half full`() {
        val rows = rows()
        val open = StoryViewerRules.open(rows, MARA)

        val after = StoryViewerRules.tick(open, rows, 10_000, StoryViewerRules.STORY_MS, motionEnabled = false)

        assertEquals(open, after, "10 s with motion off")
        assertEquals(0.5f, StoryViewerRules.fill(after, StoryViewerRules.STORY_MS, motionEnabled = false), "fill")
        assertEquals(0.25f, StoryViewerRules.fill(open.copy(elapsedMs = 1_250), 5_000, motionEnabled = true), "linear")
    }

    @Test
    fun `durations are 5 s for text and photo, the video's own for video, and 5 s for failed media`() {
        val text = story(MARA, 1)
        val photo = story(MARA, 1, type = "image/jpeg")
        val video = story(MARA, 1, type = "video/mp4")

        assertEquals(5_000L, StoryViewerRules.durationMs(text, failed = false, videoDurationMs = null), "text")
        assertEquals(5_000L, StoryViewerRules.durationMs(photo, failed = false, videoDurationMs = null), "photo")
        assertEquals(12_400L, StoryViewerRules.durationMs(video, failed = false, videoDurationMs = 12_400), "video")
        assertNull(StoryViewerRules.durationMs(video, failed = false, videoDurationMs = null), "video not ready")
        assertEquals(5_000L, StoryViewerRules.durationMs(video, failed = true, videoDurationMs = null), "failed")
        val open = StoryViewerRules.open(rows(), MARA)
        assertEquals(open, StoryViewerRules.tick(open, rows(), 9_000, null, true), "a loading story never advances")
    }

    @Test
    fun `an expired current story is skipped to the next live one, and the viewer closes when none remain`() {
        val stories = fixture()
        val open = StoryViewerRules.open(rows(stories), MARA)
        // Mara's second story (2 h ago) has expired: only her newest is left in the row.
        val later = rows(stories.filterNot { (NOW - it.timestamp) == 2 * HOUR })

        val skipped = StoryViewerRules.recut(open, later)
        assertEquals(2 to 2, StoryViewerRules.position(skipped, later), "her newest, now 2 of 2")

        assertTrue(StoryViewerRules.recut(open, emptyList()).closed, "nothing left")
        assertEquals(open, StoryViewerRules.recut(open, rows(stories)), "a live story keeps its place")
    }

    @Test
    fun `newly shown is the story a transition lands on, never a repeat`() {
        val rows = rows()
        val open = StoryViewerRules.open(rows, MARA)

        assertEquals(open.place?.story, StoryViewerRules.newlyShown(ViewerState(), open), "opening shows it")
        assertNull(StoryViewerRules.newlyShown(open, open.copy(elapsedMs = 10)), "a tick shows nothing new")
        assertNull(StoryViewerRules.newlyShown(open, open.copy(place = null)), "closing shows nothing")
    }

    private fun story(
        author: String,
        hoursAgo: Long,
        group: String? = null,
        viewed: Boolean = false,
        type: String? = null,
    ) = StoredStory(
        authorAci = author,
        timestamp = NOW - hoursAgo * HOUR,
        groupId = group,
        text = if (type == null) StoryText("t$hoursAgo", "#1C2226", StoryFont.Display) else null,
        attachment = type?.let { AttachmentPointer("a1", ByteArray(32), ByteArray(12), ByteArray(32), 10, it) },
        receivedAt = NOW - hoursAgo * HOUR,
        viewed = viewed,
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val HOUR = 3_600_000L
        const val MARA = "00000000-0000-4000-8000-0000000000a1"
        const val JONAS = "00000000-0000-4000-8000-0000000000a2"
        const val TENANTS = "tenants-union"
    }
}
