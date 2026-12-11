package app.msgr.core.stories

import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StoryViewerTest {
    private val now = 1_800_000_000_000L
    private val mara = listOf(story("mara", 1).copy(viewed = true), story("mara", 2), story("mara", 3))
    private val tenants = story("another-author", 0).copy(groupId = "tenants")
    private val stories = mara + tenants

    private fun viewer(rows: List<StoredStory> = stories, key: String = "mara"): StoryViewer = StoryViewer(
        sections(rows),
        rows,
        key,
        now,
    )

    private fun sections(rows: List<StoredStory>): StorySections = StoryFormat.sections(rows, now, { it }, { it })

    @Test
    fun `entry starts at first unviewed else first and previous reaches an already viewed story`() {
        val viewer = viewer()
        assertEquals(mara[1].timestamp, viewer.selection?.story?.timestamp, "entry")
        viewer.previous()
        assertEquals(0, viewer.selection?.index, "previous viewed story")
        val allViewed = viewer(stories.map { it.copy(viewed = true) })
        assertEquals(0, allViewed.selection?.index, "all viewed starts at first")
    }

    @Test
    fun `viewed emissions never reorder traversal and the last row exhausts once`() {
        val viewer = viewer()
        viewer.update(stories.map { it.copy(viewed = true) }, now)
        viewer.next()
        assertEquals(2, viewer.selection?.index, "Mara third")
        viewer.next()
        assertEquals(StoryOwner.Group("tenants"), viewer.selection?.row?.owner, "captured next row")
        viewer.next()
        assertEquals(StoryViewerEnd.Exhausted, viewer.end, "natural completion")
        viewer.next()
        assertNull(viewer.selection, "terminal selection")
    }

    @Test
    fun `entry reads the source a bounded number of times regardless of author count`() {
        val seed = (0 until 128).flatMap { author ->
            (0 until 3).map { offset ->
                story("author-$author", offset).copy(
                    groupId = if (author % 2 == 0) "group-$author" else null,
                    viewed = offset == 0,
                )
            }
        }.reversed()
        val sections = sections(seed)
        val rows = sections.fresh + sections.viewed
        var reads = 0
        val counted = object : AbstractList<StoredStory>() {
            override val size: Int get() = seed.size

            override fun get(index: Int): StoredStory {
                reads++
                return seed[index]
            }
        }
        val viewer = StoryViewer(sections, counted, rows.first().owner.key(), now)
        assertTrue(
            reads <= seed.size * 3,
            "entry read $reads source items for ${seed.size} stories and ${rows.size} owners",
        )
        rows.forEach { row ->
            assertEquals(row.owner, viewer.selection?.row?.owner, "captured row order")
            assertEquals(now - 9999, viewer.selection?.story?.timestamp, "first unviewed in chronological order")
            assertEquals(3, viewer.selection?.count, "stories isolated by owner")
            viewer.next()
            assertEquals(now - 9998, viewer.selection?.story?.timestamp, "last story in chronological order")
            viewer.next()
        }
        assertEquals(StoryViewerEnd.Exhausted, viewer.end, "all captured rows traversed")
    }

    @Test
    fun `expiry skips at its exact boundary independently of playback`() {
        val seed = mara.mapIndexed { index, story -> story.copy(expiresAt = now + (index + 1) * 1000L, viewed = false) }
        val viewer = viewer(seed)
        viewer.expire(now + 999)
        assertEquals(seed[0].timestamp, viewer.selection?.story?.timestamp, "one millisecond before expiry")
        viewer.expire(now + 1000)
        assertEquals(seed[1].timestamp, viewer.selection?.story?.timestamp, "at expiry")
        assertEquals(2, viewer.selection?.count, "expired bar removed")
        viewer.expire(now + 3000)
        assertEquals(StoryViewerEnd.Expired, viewer.end, "all remaining expired")
    }

    @Test
    fun `deleted rows are removed and newly received stories are not admitted`() {
        val viewer = viewer()
        viewer.update(stories - mara[1] + story("mara", 4), now)
        assertEquals(mara[2].timestamp, viewer.selection?.story?.timestamp, "deleted current skipped")
        assertEquals(2, viewer.selection?.count, "new story not captured")
        viewer.next()
        assertEquals(StoryOwner.Group("tenants"), viewer.selection?.row?.owner, "next captured row")
    }

    @Test
    fun `missing entry and explicit dismiss cannot advance another row`() {
        assertEquals(StoryViewerEnd.Expired, viewer(key = "missing").end, "missing row")
        val viewer = viewer()
        viewer.dismiss()
        viewer.next()
        viewer.expire(now + StoryRules.LIFETIME_MS)
        assertEquals(StoryViewerEnd.Dismissed, viewer.end, "explicit end preserved")
        assertNull(viewer.selection, "dismissed selection")
    }

    @Test
    fun `my own viewed stories play in the order a recipient sees the same stories`() {
        // MSGR-23.18-ANDROID: posting marks an own story viewed, a recipient's copy arrives unviewed; the rows are
        // handed over newest first, as the table reads them. Both sessions must play oldest to newest.
        val own = listOf(story("me", 3), story("me", 1), story("me", 2)).map { it.copy(viewed = true) }
        val recipientsCopy = own.map { it.copy(viewed = false) }
        val expected = own.map { it.timestamp }.sorted()
        assertEquals(expected, playedOrder(recipientsCopy, "me"), "a recipient's order")
        assertEquals(expected, playedOrder(own, "me"), "my own order")
    }

    private fun playedOrder(
        rows: List<StoredStory>,
        key: String,
    ): List<Long> {
        val viewer = viewer(rows, key)
        val played = mutableListOf<Long>()
        while (true) {
            val selection = viewer.selection ?: break
            played += selection.story.timestamp
            viewer.next()
        }
        return played
    }

    private fun story(author: String, offset: Int): StoredStory = StoredStory(
        authorAci = author,
        timestamp = now - 10_000 + offset,
        text = StoryText("story $offset", "#3E6B14", StoryFont.Display),
        receivedAt = now,
    )
}
