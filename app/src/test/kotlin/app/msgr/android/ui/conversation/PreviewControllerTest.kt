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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * The composer's link-preview gate (MSGR-5.12-ANDROID). The signal is the linked site's side: a recording
 * [PreviewTransport] under the REAL generator counts every request, so "nothing is fetched" is read off what the site
 * would have seen, not off the controller's own state. The scope is Unconfined, so a generate runs to its first
 * suspension at once and resumes when the test completes its gate — nothing sleeps.
 *
 * MSGR-5.19-ANDROID: the automatic generate waits on the controller's debounce seam. Here that is a [Window] the test
 * elapses by hand, so "the window elapsed" (the timer firing) and "the wait was stopped" (cancelled by a remove, a
 * send or the preference) are distinct, explicit steps. The default seam in [controller] never elapses, so the
 * MSGR-5.12 cases below still drive [PreviewController.generate] directly, as "Try again" does.
 *
 * MSGR-11.182-ANDROID: a generate that goes out of date is cancelled. The signal is the generator's own side — a
 * [ParkedGenerate] records the cancellation it receives — and a [LateResult] stands in for a generator that ignores
 * cancellation (LinkPreviewRuntime's NonCancellable work), whose late result must still be dropped and discarded.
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

    /** The debounce window: every wait parks on its own gate until [elapse]; a stopped wait is simply cancelled. */
    private class Window {
        private val gates = mutableListOf<CompletableDeferred<Unit>>()

        /** How many waits were started: how often an automatic generate was scheduled. */
        val started: Int get() = gates.size

        suspend fun await() {
            val gate = CompletableDeferred<Unit>()
            gates += gate
            gate.await()
        }

        /** The timer fires for every wait still parked; a stopped one is already cancelled and does nothing. */
        fun elapse() = gates.toList().forEach { it.complete(Unit) }
    }

    private val window = Window()

    /** A generate that parks until it is cancelled; records the urls it started for and how many were cancelled. */
    private class ParkedGenerate {
        val started = mutableListOf<String>()
        var cancelled = 0

        suspend fun run(url: String): PreviewDraft {
            started += url
            try {
                awaitCancellation()
            } catch (stop: CancellationException) {
                cancelled++
                throw stop
            }
        }
    }

    /** A generate that ignores cancellation and returns whatever [complete] hands it, however late. */
    private class LateResult {
        private var resume: ((PreviewDraft) -> Unit)? = null

        suspend fun await(): PreviewDraft = suspendCoroutine { done -> resume = { done.resume(it) } }

        fun complete(draft: PreviewDraft) = checkNotNull(resume) { "no generate is waiting" }(draft)
    }

    private fun controller(
        generator: suspend (String) -> PreviewDraft = { realGenerator.generate(it) },
        discard: (PreparedThumbnail) -> Unit = {},
        debounce: suspend () -> Unit = { awaitCancellation() },
    ) = PreviewController(scope, generator, discard, debounce)

    private fun autoController(
        generator: suspend (String) -> PreviewDraft = { realGenerator.generate(it) },
    ) = controller(generator = generator, debounce = { window.await() })

    @Test
    fun `typing an https link with previews on fetches its preview once the window elapses, with no Generate`() {
        val previews = autoController().apply { setEnabled(true) }

        previews.onDraftChanged("see $URL")
        assertEquals(emptyList<String>(), site.requests, "fetched inside the debounce window")

        window.elapse()

        assertEquals(listOf(URL), site.requests, "the site's requests after the window")
        assertEquals(PreviewDraft.Loaded(URL, LinkPreview(URL, "Agenda")), previews.draft.value, "loaded")
    }

    @Test
    fun `keystrokes inside the window coalesce into one request for the final link`() {
        val previews = autoController().apply { setEnabled(true) }

        listOf("see https://example.org", "see https://example.org/ag", "see $URL", "see $URL ok").forEach {
            previews.onDraftChanged(it)
        }
        window.elapse()

        assertEquals(listOf(URL), site.requests, "requests for one typing burst")
    }

    @Test
    fun `previews turned on after the link was typed fetch it once the window elapses`() {
        val previews = autoController()
        previews.onDraftChanged("see $URL")

        previews.setEnabled(true)
        window.elapse()

        assertEquals(listOf(URL), site.requests, "the site's requests after the preference read on")
    }

    @Test
    fun `with previews off, typing a link fetches nothing and shows no card - turning them on does`() {
        val previews = autoController().apply { setEnabled(false) }

        previews.onDraftChanged("see $URL")
        window.elapse()

        assertEquals(emptyList<String>(), site.requests, "the site saw a request with previews off")
        assertEquals(PreviewDraft.NoUrl, previews.draft.value, "card state with previews off")
        assertEquals(0, window.started, "an automatic generate was scheduled with previews off")

        // The same draft and window: the signal this gate holds back does arrive once previews are on.
        previews.setEnabled(true)
        window.elapse()

        assertEquals(listOf(URL), site.requests, "the site's requests once previews are on")
    }

    @Test
    fun `a removed automatic preview is not fetched again while the same first link stays in the draft`() {
        val previews = autoController().apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")
        window.elapse()
        assertEquals(listOf(URL), site.requests, "the automatic generate")

        previews.remove()
        listOf("see $URL,", "see $URL, more", "see $URL, more text").forEach {
            previews.onDraftChanged(it)
            window.elapse()
        }

        assertEquals(listOf(URL), site.requests, "the site's requests after Remove")
        assertEquals(PreviewDraft.Removed(URL), previews.draft.value, "state after Remove and more typing")
        assertEquals(null, previews.takeForSend("see $URL, more text"), "a removed preview was sent")
    }

    @Test
    fun `Remove inside the window stops it before it fires - nothing is fetched`() {
        val previews = autoController().apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")
        assertEquals(1, window.started, "automatic generates scheduled")

        previews.remove()
        window.elapse()

        assertEquals(emptyList<String>(), site.requests, "the site saw a request after Remove")
        assertEquals(PreviewDraft.Removed(URL), previews.draft.value, "state")
    }

    @Test
    fun `sending or leaving inside the window fetches nothing`() {
        val sending = autoController().apply { setEnabled(true) }
        sending.onDraftChanged("see $URL")
        assertEquals(null, sending.takeForSend("see $URL"), "sent before the window elapsed")
        val leaving = autoController().apply { setEnabled(true) }
        leaving.onDraftChanged("see $OTHER")
        leaving.release()

        window.elapse()

        assertEquals(emptyList<String>(), site.requests, "the site saw a request after send/release")
        assertEquals(PreviewDraft.NoUrl, sending.draft.value, "the next draft")
    }

    @Test
    fun `a failed automatic preview is never retried by itself - Try again stays manual`() {
        var calls = 0
        val previews =
            autoController(
                generator = { url ->
                    calls++
                    PreviewDraft.Failed(url, PreviewFailure.Timeout)
                },
            ).apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")
        window.elapse()
        assertEquals(PreviewDraft.Failed(URL, PreviewFailure.Timeout), previews.draft.value, "failed")

        previews.onDraftChanged("see $URL and more")
        previews.setEnabled(true)
        window.elapse()
        assertEquals(1, calls, "generator calls without Try again")

        previews.generate()
        assertEquals(2, calls, "generator calls after Try again")
    }

    @Test
    fun `with previews on, an https link is offered and nothing is fetched while the window is open`() {
        val previews = controller().apply { setEnabled(true) }

        previews.onDraftChanged("see $URL")

        assertEquals(PreviewDraft.Available(URL), previews.draft.value, "offered")
        assertEquals(emptyList<String>(), site.requests, "fetched before the window elapsed")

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
        val gate = LateResult()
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
        val gate = LateResult()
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
        val gate = LateResult()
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

    @Test
    fun `Remove while loading cancels the generate in flight`() {
        val parked = ParkedGenerate()
        val previews = controller(generator = parked::run).apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")
        previews.generate()
        assertEquals(PreviewDraft.Loading(URL), previews.draft.value, "loading")

        previews.remove()

        assertEquals(1, parked.cancelled, "cancelled generates after Remove")
        assertEquals(PreviewDraft.Removed(URL), previews.draft.value, "state after Remove")
    }

    @Test
    fun `the first link changing while loading cancels the generate in flight`() {
        val parked = ParkedGenerate()
        val previews = controller(generator = parked::run).apply { setEnabled(true) }
        previews.onDraftChanged("see $URL")
        previews.generate()

        previews.onDraftChanged("see $OTHER")

        assertEquals(1, parked.cancelled, "cancelled generates after the link changed")
        assertEquals(PreviewDraft.Available(OTHER), previews.draft.value, "the new link is offered")
    }

    @Test
    fun `sending or leaving while loading cancels the generate in flight`() {
        val parked = ParkedGenerate()
        val sending = controller(generator = parked::run).apply { setEnabled(true) }
        sending.onDraftChanged("see $URL")
        sending.generate()
        assertEquals(null, sending.takeForSend("see $URL"), "a loading preview was sent")
        assertEquals(1, parked.cancelled, "cancelled generates after the send")

        val leaving = controller(generator = parked::run).apply { setEnabled(true) }
        leaving.onDraftChanged("see $URL")
        leaving.generate()
        leaving.release()

        assertEquals(listOf(URL, URL), parked.started, "generates started")
        assertEquals(2, parked.cancelled, "cancelled generates after the send and the release")
    }

    @Test
    fun `pausing mid-URL never leaves two automatic generates in flight`() {
        val parked = ParkedGenerate()
        val previews = autoController(generator = parked::run).apply { setEnabled(true) }
        previews.onDraftChanged("see $HALF_TYPED")
        window.elapse()
        assertEquals(listOf(HALF_TYPED), parked.started, "generate for the half-typed link")

        previews.onDraftChanged("see $URL")
        assertEquals(1, parked.cancelled, "the half-typed link's generate after the link changed")
        window.elapse()

        assertEquals(listOf(HALF_TYPED, URL), parked.started, "generates started")
        assertEquals(1, parked.started.size - parked.cancelled, "generates still in flight")
        assertEquals(PreviewDraft.Loading(URL), previews.draft.value, "loading the final link")
    }

    private companion object {
        const val HALF_TYPED = "https://example.org/ag"
        const val URL = "https://example.org/agenda"
        const val OTHER = "https://other.example/"
    }
}
