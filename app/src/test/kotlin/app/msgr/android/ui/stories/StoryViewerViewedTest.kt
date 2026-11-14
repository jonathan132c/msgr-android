package app.msgr.android.ui.stories

import app.msgr.core.attachments.AttachmentSink
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.stories.InMemoryStoryStore
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryOwner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * MSGR-23.11-ANDROID AC3: viewing marks each shown story viewed LOCALLY — the store's viewed flag, and Mara's row in
 * StoryFormat's Viewed section after all three — while the relay (every request the viewer's one network seam, the
 * media fetcher, could make, plus the object store) records zero submitted envelopes. The session is wired exactly as
 * StoryViewerRoute wires it: markViewed is the store's.
 */
class StoryViewerViewedTest {
    @TempDir
    lateinit var dir: File

    /** A fake relay that records every request it is sent; nothing is ever expected. */
    private class RecordingRelay :
        HttpTransport,
        BlobTransport {
        val requests = mutableListOf<String>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += "${request.method} ${request.path}"
            return HttpResponse(NOT_FOUND, "")
        }

        override fun put(
            url: String,
            headers: Map<String, String>,
            contentLength: Long,
            open: () -> InputStream,
        ): Int {
            requests += "PUT $url"
            return NOT_FOUND
        }

        override fun get(
            url: String,
            sink: OutputStream,
        ): Int {
            requests += "GET $url"
            return NOT_FOUND
        }
    }

    private val store = InMemoryStoryStore()
    private val relay = RecordingRelay()
    private val conversations =
        listOf(ConversationRow(id = "c-mara", kind = ConversationKind.Direct, peerAci = MARA, title = "Mara Okafor"))

    private fun rows() = viewerRows(store.all(), conversations, NOW)

    /** What the route does for a shown story: fetch its attachment (text stories have none) through the relay. */
    private fun show(state: ViewerState) {
        val story = StoryViewerRules.current(state, rows()) ?: return
        val pointer = story.attachment ?: return
        StoryMediaFetcher(relay, relay, dir, NoSink).fetch(story.authorAci, story.timestamp, pointer)
    }

    @Test
    fun `each shown story is marked viewed locally, the row moves to Viewed, and the relay records nothing`() {
        listOf(3L, 2L, 1L).forEach { check(store.insert(story(it))) { "seed" } }
        val session = StoryViewerSession(store::markViewed)

        show(session.open(rows(), MARA))
        assertEquals(listOf(true, false, false), viewedOldestFirst(), "after the first is shown")

        show(session.next(rows()))
        show(session.next(rows()))
        assertEquals(listOf(true, true, true), viewedOldestFirst(), "after all three")

        val sections = StoryFormat.sections(store.all(), NOW, { "Mara Okafor" }, { "Group" })
        assertEquals(listOf(StoryOwner.Person(MARA)), sections.viewed.map { it.owner }, "Mara's row in Viewed")
        assertTrue(sections.fresh.isEmpty(), "New: ${sections.fresh}")
        assertEquals(emptyList<String>(), relay.requests, "requests the relay recorded (no envelope may be sent)")
        assertTrue(relay.requests.none { it.startsWith("PUT /messages") }, "submitted envelopes: ${relay.requests}")
    }

    @Test
    fun `a story is marked once, however long it is shown or re-cut`() {
        check(store.insert(story(1)))
        val marked = mutableListOf<Long>()
        val session = StoryViewerSession { aci, ts -> marked += ts.also { store.markViewed(aci, it) } }

        session.open(rows(), MARA)
        session.tick(rows(), 1_000, StoryViewerRules.STORY_MS, motionEnabled = true)
        session.recut(rows())
        session.hold(true)

        assertEquals(1, marked.size, "marks: $marked")
    }

    private fun viewedOldestFirst(): List<Boolean> = store.all().sortedBy { it.timestamp }.map { it.viewed }

    private object NoSink : AttachmentSink {
        override fun open(
            messageId: String,
            index: Int,
        ): OutputStream = error("nothing is downloaded for a text story")

        override fun delete(
            messageId: String,
            index: Int,
        ) = Unit
    }

    private fun story(hoursAgo: Long) = StoredStory(
        authorAci = MARA,
        timestamp = NOW - hoursAgo * HOUR,
        text = StoryText("story $hoursAgo", "#1C2226", StoryFont.Body),
        receivedAt = NOW - hoursAgo * HOUR,
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val HOUR = 3_600_000L
        const val NOT_FOUND = 404
        const val MARA = "00000000-0000-4000-8000-0000000000a1"
    }
}
