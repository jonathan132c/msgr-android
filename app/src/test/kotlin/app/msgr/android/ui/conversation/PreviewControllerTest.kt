package app.msgr.android.ui.conversation

import app.msgr.core.content.LinkPreview
import app.msgr.core.previews.HostResolver
import app.msgr.core.previews.LinkPreviewFetcher
import app.msgr.core.previews.LinkPreviewGenerator
import app.msgr.core.previews.PreparedThumbnail
import app.msgr.core.previews.PreviewDraft
import app.msgr.core.previews.PreviewFailure
import app.msgr.core.previews.PreviewResponse
import app.msgr.core.previews.PreviewTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress

/**
 * The composer's link-preview gate (MSGR-5.12-ANDROID). The signal is the linked site's side: a recording
 * [PreviewTransport] under the REAL generator counts every request, so "nothing is fetched" is read off what the site
 * would have seen, not off the controller's own state. The scope is Unconfined, so a generate runs to its first
 * suspension at once and resumes when the test completes its gate — nothing sleeps.
 */
class PreviewControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterEach
    fun cancelScope() = scope.cancel()

    /** The linked site: answers every GET with a small page, and records it. */
    private class RecordingSite : PreviewTransport {
        val requests = mutableListOf<String>()

        override fun get(
            url: String,
            timeoutMs: Long,
        ): PreviewResponse {
            requests += url
            val page = "<title>Agenda</title>".toByteArray()
            return PreviewResponse(200, null, "text/html", page.size.toLong(), ByteArrayInputStream(page))
        }
    }

    private val site = RecordingSite()
    private val publicDns = HostResolver { listOf(InetAddress.getByName("203.0.113.7")) }
    private val realGenerator =
        LinkPreviewGenerator(LinkPreviewFetcher(site, publicDns) { 0L }, { null }, { _, _ -> error("no image") })

    private fun controller(
        generator: suspend (String) -> PreviewDraft = { realGenerator.generate(it) },
        discard: (PreparedThumbnail) -> Unit = {},
    ) = PreviewController(scope, generator, discard)

    @Test
    fun `with previews on, an https link is offered and nothing is fetched until Generate`() {
        val previews = controller().apply { setEnabled(true) }

        previews.onDraftChanged("see $URL")

        assertEquals(PreviewDraft.Available(URL), previews.draft.value, "offered")
        assertEquals(emptyList<String>(), site.requests, "fetched before Generate")

        previews.generate()

        assertEquals(listOf(URL), site.requests, "Generate fetched")
        assertEquals(PreviewDraft.Loaded(URL, LinkPreview(URL, "Agenda")), previews.draft.value, "loaded")
    }

    @Test
    fun `with previews off, Generate fetches nothing and nothing is offered`() {
        val previews = controller().apply { setEnabled(false) }
        previews.onDraftChanged("see $URL")

        previews.generate()

        assertEquals(PreviewDraft.NoUrl, previews.draft.value, "offered with previews off")
        assertEquals(emptyList<String>(), site.requests, "the site saw a request with previews off")
    }

    @Test
    fun `after Remove, Generate fetches nothing and the send is text only`() {
        val previews = controller().apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")

        previews.remove()
        previews.generate()
        previews.onDraftChanged("see $URL, more text")
        val sent = previews.takeForSend("see $URL, more text")

        assertEquals(null, sent, "a removed preview was sent")
        assertEquals(emptyList<String>(), site.requests, "the site saw a request after Remove")
    }

    @Test
    fun `turning previews off while loaded drops the preview and its thumbnail`() {
        val discarded = mutableListOf<PreparedThumbnail>()
        val thumbnail = PreparedThumbnail(byteArrayOf(1), "outbox-1")
        val previews =
            controller(
                generator = { PreviewDraft.Loaded(it, LinkPreview(it), thumbnail) },
                discard = { discarded += it },
            )
        previews.setEnabled(true)
        previews.onDraftChanged("see $URL")
        previews.generate()

        previews.setEnabled(false)

        assertEquals(PreviewDraft.NoUrl, previews.draft.value, "state with previews off")
        assertEquals(listOf(thumbnail), discarded, "the unsent thumbnail was kept")
        assertEquals(null, previews.takeForSend("see $URL"), "sent with previews off")
    }

    @Test
    fun `send never waits - a draft sent while loading goes text only and the late result is dropped`() {
        val gate = CompletableDeferred<PreviewDraft>()
        val discarded = mutableListOf<PreparedThumbnail>()
        val previews = controller(generator = { gate.await() }, discard = { discarded += it })
        previews.setEnabled(true)
        previews.onDraftChanged("see $URL")
        previews.generate()
        assertEquals(PreviewDraft.Loading(URL), previews.draft.value, "loading")

        val sent = previews.takeForSend("see $URL")
        val late = PreparedThumbnail(byteArrayOf(2), "outbox-late")
        gate.complete(PreviewDraft.Loaded(URL, LinkPreview(URL), late))

        assertEquals(null, sent, "a loading preview was sent")
        assertEquals(PreviewDraft.NoUrl, previews.draft.value, "the next draft inherited the late preview")
        assertEquals(listOf(late), discarded, "the late thumbnail was kept")
    }

    @Test
    fun `a generate that lands after the link changed is dropped and its thumbnail discarded`() {
        val gate = CompletableDeferred<PreviewDraft>()
        val discarded = mutableListOf<PreparedThumbnail>()
        val previews = controller(generator = { gate.await() }, discard = { discarded += it })
        previews.setEnabled(true)
        previews.onDraftChanged("see $URL")
        previews.generate()

        previews.onDraftChanged("see $OTHER")
        val late = PreparedThumbnail(byteArrayOf(3), "outbox-old")
        gate.complete(PreviewDraft.Loaded(URL, LinkPreview(URL), late))

        assertEquals(PreviewDraft.Available(OTHER), previews.draft.value, "the old link's preview landed")
        assertEquals(listOf(late), discarded, "the old link's thumbnail was kept")
    }

    @Test
    fun `a loaded preview is handed to the send with its thumbnail kept, and a failure can be retried`() {
        val discarded = mutableListOf<PreparedThumbnail>()
        var calls = 0
        val thumbnail = PreparedThumbnail(byteArrayOf(4), "outbox-4")
        val previews =
            controller(
                generator = { url ->
                    calls++
                    if (calls == 1) {
                        PreviewDraft.Failed(url, PreviewFailure.Timeout)
                    } else {
                        PreviewDraft.Loaded(url, LinkPreview(url, "t"), thumbnail)
                    }
                },
                discard = { discarded += it },
            ).apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")

        previews.generate()
        assertEquals(PreviewDraft.Failed(URL, PreviewFailure.Timeout), previews.draft.value, "first try")
        previews.generate()
        val sent = previews.takeForSend("see $URL")

        assertEquals(2, calls, "generator calls")
        assertEquals(thumbnail, sent?.thumbnail, "the loaded thumbnail")
        assertTrue(discarded.isEmpty(), "the sent thumbnail was discarded: $discarded")
        assertEquals(PreviewDraft.NoUrl, previews.draft.value, "the next draft starts clean")
    }

    @Test
    fun `release discards an unsent loaded thumbnail and leaves no preview`() {
        val discarded = mutableListOf<PreparedThumbnail>()
        val thumbnail = PreparedThumbnail(byteArrayOf(5), "outbox-5")
        val previews =
            controller(
                generator = { PreviewDraft.Loaded(it, LinkPreview(it), thumbnail) },
                discard = { discarded += it },
            ).apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")
        previews.generate()
        assertEquals(PreviewDraft.Loaded(URL, LinkPreview(URL), thumbnail), previews.draft.value, "loaded")

        previews.release()

        assertEquals(listOf(thumbnail), discarded, "the unsent thumbnail left behind")
        assertEquals(PreviewDraft.NoUrl, previews.draft.value, "state after release")
    }

    @Test
    fun `release after the send discards nothing - the sent thumbnail is the sender's`() {
        val discarded = mutableListOf<PreparedThumbnail>()
        val thumbnail = PreparedThumbnail(byteArrayOf(6), "outbox-6")
        val previews =
            controller(
                generator = { PreviewDraft.Loaded(it, LinkPreview(it), thumbnail) },
                discard = { discarded += it },
            ).apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")
        previews.generate()
        val sent = previews.takeForSend("see $URL")

        previews.release()

        assertEquals(thumbnail, sent?.thumbnail, "the sent thumbnail")
        assertTrue(discarded.isEmpty(), "a sent thumbnail was discarded: $discarded")
    }

    @Test
    fun `release with nothing loaded discards nothing`() {
        val discarded = mutableListOf<PreparedThumbnail>()
        val previews =
            controller(
                generator = { PreviewDraft.Failed(it, PreviewFailure.Timeout) },
                discard = { discarded += it },
            ).apply { setEnabled(true) }

        previews.release()
        previews.onDraftChanged("see $URL")
        previews.release()
        previews.onDraftChanged("see $URL")
        previews.generate()
        assertEquals(PreviewDraft.Failed(URL, PreviewFailure.Timeout), previews.draft.value, "failed")
        previews.release()

        assertTrue(discarded.isEmpty(), "discarded with nothing loaded: $discarded")
    }

    @Test
    fun `a generate that lands after release is dropped and its thumbnail discarded`() {
        val gate = CompletableDeferred<PreviewDraft>()
        val discarded = mutableListOf<PreparedThumbnail>()
        val previews = controller(generator = { gate.await() }, discard = { discarded += it })
        previews.setEnabled(true)
        previews.onDraftChanged("see $URL")
        previews.generate()
        assertEquals(PreviewDraft.Loading(URL), previews.draft.value, "loading")

        previews.release()
        val late = PreparedThumbnail(byteArrayOf(7), "outbox-late-7")
        gate.complete(PreviewDraft.Loaded(URL, LinkPreview(URL), late))

        assertEquals(PreviewDraft.NoUrl, previews.draft.value, "the released draft took the late preview")
        assertEquals(listOf(late), discarded, "the late thumbnail was kept")
    }

    private companion object {
        const val URL = "https://example.org/agenda"
        const val OTHER = "https://other.example/"
    }
}
