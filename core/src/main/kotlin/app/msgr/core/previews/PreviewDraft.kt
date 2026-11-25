package app.msgr.core.previews

import app.msgr.core.content.LinkPreview
import app.msgr.core.conversation.LinkPreviews

/**
 * A thumbnail the sender already re-encoded and uploaded (MSGR-5.12-ANDROID): the JPEG [bytes] this device keeps as
 * the message's local copy, and the encrypted [outboxFile] deleted once the send is over (or the preview is dropped).
 */
class PreparedThumbnail(
    val bytes: ByteArray,
    val outboxFile: String?,
) {
    override fun toString(): String = "PreparedThumbnail(bytes=${bytes.size})"
}

/**
 * The composer's link-preview state for the current draft (MSGR-5.12-ANDROID). The only way to [Loading] — the only
 * state in which the linked site is contacted — is a generate on an [Available] (or [Failed]) draft while the
 * preference is on: since MSGR-5.19-ANDROID the composer generates an [Available] draft by itself after a pause in
 * typing, and a [Failed] one only on "Try again"; [Removed] and the preference being off never generate. Sending
 * never waits on it: a draft sent in any state but [Loaded] goes out text only.
 */
sealed interface PreviewDraft {
    /** The https link this state is about; null for [NoUrl]. */
    val url: String?

    /** The draft has no https link (or previews are off): nothing is offered. */
    data object NoUrl : PreviewDraft {
        override val url: String? = null
    }

    /** A preview is offered for [url] and nothing has been fetched yet (it generates after a pause in typing). */
    data class Available(
        override val url: String,
    ) : PreviewDraft

    /** The preview of [url] is being generated. */
    data class Loading(
        override val url: String,
    ) : PreviewDraft

    /** [preview] (its image already uploaded, [thumbnail] its local copy) goes out with the draft. */
    data class Loaded(
        override val url: String,
        val preview: LinkPreview,
        val thumbnail: PreparedThumbnail? = null,
    ) : PreviewDraft

    /** Generating failed with [failure]; the draft still sends, text only, and "Try again" may generate again. */
    data class Failed(
        override val url: String,
        val failure: PreviewFailure,
    ) : PreviewDraft

    /** The user removed the preview of [url] for this draft: nothing is offered or fetched for it again. */
    data class Removed(
        override val url: String,
    ) : PreviewDraft
}

/** The transitions of [PreviewDraft]; pure, so the composer's gating is a JVM test. */
object PreviewDrafts {
    /**
     * The state after the draft became [draft] with previews [enabled]: the same link keeps its state (a removed
     * preview stays removed while the user keeps typing); a different first https link starts over at
     * [PreviewDraft.Available]; no link, or previews off, is [PreviewDraft.NoUrl].
     */
    fun onDraftChanged(
        current: PreviewDraft,
        draft: String,
        enabled: Boolean,
    ): PreviewDraft {
        val url = if (enabled) LinkPreviews.firstHttpsUrl(draft) else null
        return when {
            url == null -> PreviewDraft.NoUrl
            url == current.url -> current
            else -> PreviewDraft.Available(url)
        }
    }

    /** True when a generate may run now: previews [enabled] and [current] offers it (or failed before). */
    fun canGenerate(
        current: PreviewDraft,
        enabled: Boolean,
    ): Boolean = enabled && (current is PreviewDraft.Available || current is PreviewDraft.Failed)

    /** What sending [body] carries: the loaded preview while its url is still one of [body]'s links, else nothing. */
    fun toSend(
        current: PreviewDraft,
        body: String,
    ): PreviewDraft.Loaded? = (current as? PreviewDraft.Loaded)?.takeIf { LinkPreviews.matchesBody(body, it.url) }
}
