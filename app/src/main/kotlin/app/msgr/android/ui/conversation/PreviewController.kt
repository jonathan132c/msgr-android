package app.msgr.android.ui.conversation

import app.msgr.core.previews.PreparedThumbnail
import app.msgr.core.previews.PreviewDraft
import app.msgr.core.previews.PreviewDrafts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The body a send (or, since MSGR-5.19-ANDROID, a composer change) hands the preview controller: none while editing,
 * since an edit carries no preview — so an edit's text never offers or automatically generates one.
 */
internal fun previewBody(
    composer: ComposerState,
    body: String,
): String = if (composer.editing == null) body else ""

/**
 * How long the draft's first https link must stay unchanged before its preview is generated automatically
 * (MSGR-5.19-ANDROID): a pause in typing, so typing a link never fetches once per keystroke.
 */
const val AUTO_GENERATE_DEBOUNCE_MS = 400L

/**
 * The composer's link preview (MSGR-5.12-ANDROID), in the AttachmentController pattern but free of Android types so
 * its gating is a JVM test: [draft] follows the composer text through :core's [PreviewDrafts], and the only call that
 * reaches [generator] — the only path to the linked site — is [generate] on a draft that offers it while [enabled].
 *
 * MSGR-5.19-ANDROID: a draft that offers a preview generates it automatically once [debounce] has passed with the
 * draft unchanged — every text change (or the preference reading on) while [PreviewDraft.Available] restarts the
 * wait, and [generate] runs only if the draft still offers a preview when the wait ends. Removing the preview, the
 * preference being off, the link leaving the draft, a send or leaving the conversation stops a pending wait, and a
 * [PreviewDraft.Removed] or [PreviewDraft.Failed] draft never schedules one: a removed preview is not fetched again
 * while its link stays first, and a failure is retried only by "Try again". Sending never waits: [takeForSend] hands
 * over whatever is Loaded (or nothing) and starts the next draft clean.
 *
 * MSGR-11.182-ANDROID: a generate that no longer applies — the link changed, the preview was removed, the draft was
 * sent or the conversation left — is cancelled, so pausing mid-URL never leaves two generates in flight. A [generator]
 * that finishes its work despite the cancellation (LinkPreviewRuntime's blocking fetch runs NonCancellable and skips
 * the thumbnail upload once its caller is cancelled) owns a result its cancelled caller never receives; a result that
 * does arrive after the generate went stale is dropped and its uploaded thumbnail handed to [discard]. A generation
 * number tells a stale result from the current one. Runs on [scope] (the conversation route's); [generator] moves its
 * own blocking work off the main thread and off the protocol lock.
 */
class PreviewController(
    private val scope: CoroutineScope,
    private val generator: suspend (url: String) -> PreviewDraft,
    private val discard: (PreparedThumbnail) -> Unit = {},
    private val debounce: suspend () -> Unit = { delay(AUTO_GENERATE_DEBOUNCE_MS) },
) {
    private val state = MutableStateFlow<PreviewDraft>(PreviewDraft.NoUrl)
    private var generation = 0
    private var text = ""
    private var pending: Job? = null
    private var inFlight: Job? = null

    /** What the composer shows for the current draft. */
    val draft: StateFlow<PreviewDraft> = state.asStateFlow()

    /** The link_previews preference; off clears the draft's preview and offers none. */
    var enabled: Boolean = false
        private set

    /** The preference changed (or was first read). */
    fun setEnabled(on: Boolean) {
        enabled = on
        update(PreviewDrafts.onDraftChanged(state.value, text, on))
        scheduleAutoGenerate()
    }

    /** The composer text became [newText]. */
    fun onDraftChanged(newText: String) {
        text = newText
        update(PreviewDrafts.onDraftChanged(state.value, newText, enabled))
        scheduleAutoGenerate()
    }

    /** The automatic generate, or "Try again": fetches only when the draft offers it and previews are on. */
    fun generate() {
        val current = state.value
        val url = current.url
        if (url == null || !PreviewDrafts.canGenerate(current, enabled)) return
        stopAutoGenerate()
        stopGenerate()
        val ticket = ++generation
        state.value = PreviewDraft.Loading(url)
        inFlight =
            scope.launch {
                val result = generator(url)
                if (ticket == generation && state.value == PreviewDraft.Loading(url)) {
                    state.value = result
                } else {
                    (result as? PreviewDraft.Loaded)?.thumbnail?.let(discard)
                }
            }
    }

    /** "Remove preview": nothing is offered or fetched again for this link in this draft. */
    fun remove() {
        val url = state.value.url ?: return
        update(PreviewDraft.Removed(url))
    }

    /**
     * Send was tapped with [body]: the Loaded preview it carries, or null (text only), and the controller starts the
     * next draft empty. The handed-over thumbnail is the sender's to keep, so it is not discarded here.
     */
    fun takeForSend(body: String): PreviewDraft.Loaded? {
        val current = state.value
        val sent = PreviewDrafts.toSend(current, body)
        stopAutoGenerate()
        stopGenerate()
        generation++
        text = ""
        state.value = PreviewDraft.NoUrl
        if (current is PreviewDraft.Loaded && sent == null) current.thumbnail?.let(discard)
        return sent
    }

    /**
     * The conversation is being left (MSGR-11.44-ANDROID): the route's composition is going away, so nothing will
     * send or clear this draft again. An unsent Loaded thumbnail is discarded — otherwise its encrypted upload stays
     * in the outbox directory — and a generate in flight is cancelled (a late result is still discarded by [generate]).
     * A thumbnail [takeForSend] already handed over is the sender's and is never seen here (the draft is NoUrl then).
     */
    fun release() {
        val current = state.value
        stopAutoGenerate()
        stopGenerate()
        generation++
        state.value = PreviewDraft.NoUrl
        if (current is PreviewDraft.Loaded) current.thumbnail?.let(discard)
    }

    /** Moves to [next]; a generate in flight is cancelled as stale, and a loaded thumbnail left behind is discarded. */
    private fun update(next: PreviewDraft) {
        val current = state.value
        if (next !is PreviewDraft.Available) stopAutoGenerate()
        if (next == current) return
        if (current is PreviewDraft.Loading) {
            generation++
            stopGenerate()
        }
        if (current is PreviewDraft.Loaded) current.thumbnail?.let(discard)
        state.value = next
    }

    /**
     * (Re)starts the wait before the automatic generate while the draft offers a preview with previews on; the wait's
     * end re-checks the draft, so a state that moved on meanwhile refuses.
     */
    private fun scheduleAutoGenerate() {
        stopAutoGenerate()
        if (!enabled || state.value !is PreviewDraft.Available) return
        pending =
            scope.launch {
                debounce()
                if (state.value is PreviewDraft.Available) generate()
            }
    }

    private fun stopAutoGenerate() {
        pending?.cancel()
        pending = null
    }

    /** Cancels the generate in flight, if any: called only once it has gone stale (its generation already passed). */
    private fun stopGenerate() {
        inFlight?.cancel()
        inFlight = null
    }
}
