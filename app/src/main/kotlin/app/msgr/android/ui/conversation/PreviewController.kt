package app.msgr.android.ui.conversation

import app.msgr.core.previews.PreparedThumbnail
import app.msgr.core.previews.PreviewDraft
import app.msgr.core.previews.PreviewDrafts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The body a send hands the preview controller: none while editing, since an edit carries no preview. */
internal fun previewBody(
    composer: ComposerState,
    body: String,
): String = if (composer.editing == null) body else ""

/**
 * The composer's link preview (MSGR-5.12-ANDROID), in the AttachmentController pattern but free of Android types so
 * its gating is a JVM test: [draft] follows the composer text through :core's [PreviewDrafts], and the ONLY call that
 * reaches [generator] — the only path to the linked site — is [generate] on a draft that offers it while [enabled].
 * Removing the preview, the preference being off, or the link leaving the draft never generates. Sending never waits:
 * [takeForSend] hands over whatever is Loaded (or nothing) and starts the next draft clean.
 *
 * A generate is bounded by the fetch policy (10 s), so one that no longer applies — the link changed, the preview was
 * removed or sent without it — is left to finish and its result dropped, its uploaded thumbnail handed to [discard];
 * a generation number tells a stale result from the current one. Runs on [scope] (the conversation route's);
 * [generator] moves its own blocking work off the main thread and off the protocol lock.
 */
class PreviewController(
    private val scope: CoroutineScope,
    private val generator: suspend (url: String) -> PreviewDraft,
    private val discard: (PreparedThumbnail) -> Unit = {},
) {
    private val state = MutableStateFlow<PreviewDraft>(PreviewDraft.NoUrl)
    private var generation = 0
    private var text = ""

    /** What the composer shows for the current draft. */
    val draft: StateFlow<PreviewDraft> = state.asStateFlow()

    /** The link_previews preference; off clears the draft's preview and offers none. */
    var enabled: Boolean = false
        private set

    /** The preference changed (or was first read). */
    fun setEnabled(on: Boolean) {
        enabled = on
        update(PreviewDrafts.onDraftChanged(state.value, text, on))
    }

    /** The composer text became [newText]. */
    fun onDraftChanged(newText: String) {
        text = newText
        update(PreviewDrafts.onDraftChanged(state.value, newText, enabled))
    }

    /** "Generate preview": fetches only when the current draft offers it and previews are on. */
    fun generate() {
        val current = state.value
        val url = current.url
        if (url == null || !PreviewDrafts.canGenerate(current, enabled)) return
        val ticket = ++generation
        state.value = PreviewDraft.Loading(url)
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
        generation++
        text = ""
        state.value = PreviewDraft.NoUrl
        if (current is PreviewDraft.Loaded && sent == null) current.thumbnail?.let(discard)
        return sent
    }

    /**
     * The conversation is being left (MSGR-11.44-ANDROID): the route's composition is going away, so nothing will
     * send or clear this draft again. An unsent Loaded thumbnail is discarded — otherwise its encrypted upload stays
     * in the outbox directory — and a generate in flight becomes stale, so its late result is discarded by [generate].
     * A thumbnail [takeForSend] already handed over is the sender's and is never seen here (the draft is NoUrl then).
     */
    fun release() {
        val current = state.value
        generation++
        state.value = PreviewDraft.NoUrl
        if (current is PreviewDraft.Loaded) current.thumbnail?.let(discard)
    }

    /** Moves to [next]; a generate in flight becomes stale, and a loaded thumbnail left behind is discarded. */
    private fun update(next: PreviewDraft) {
        val current = state.value
        if (next == current) return
        if (current is PreviewDraft.Loading) generation++
        if (current is PreviewDraft.Loaded) current.thumbnail?.let(discard)
        state.value = next
    }
}
