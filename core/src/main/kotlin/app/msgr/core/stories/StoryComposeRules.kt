package app.msgr.core.stories

import app.msgr.core.content.LinkPreview
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.conversation.MessageLinks

/** The New story screen's three tabs (MSGR-23.8-ANDROID), with the token the `stories/compose?tab=` route carries. */
enum class StoryComposeTab(
    val token: String,
) {
    Text("text"),
    Photo("photo"),
    Video("video"),
    ;

    /** Route-argument parsing. */
    companion object {
        /** The tab named by [token], or null for anything else: an unknown token is refused, never defaulted. */
        fun parse(token: String?): StoryComposeTab? = entries.firstOrNull { it.token == token }
    }
}

/** One of the six named text-story backgrounds: its label on the swatch row and its wire colour. */
data class StorySwatch(
    val name: String,
    val hex: String,
)

/** Why an "Add link" entry was refused. */
enum class StoryLinkError {
    /** The entry is not an https link with a host. */
    UseHttps,
}

/**
 * The New story screen's pure rules (MSGR-23.8-ANDROID, design/msgr/StoryCompose.dc.html): the font cycle, the six
 * swatches, the text and caption caps, when Post is enabled, when leaving asks first, the link rule and the 30-second
 * video limit. Pure so every one is JVM-tested and the Compose screen only renders them.
 */
object StoryComposeRules {
    /** The longest story text, in UTF-16 chars. */
    const val TEXT_MAX = 700

    /** The longest photo or video caption, in UTF-16 chars. */
    const val CAPTION_MAX = 200

    /** The longest video a story accepts, in whole seconds. */
    const val VIDEO_MAX_SECONDS = 30

    private const val MS_PER_SECOND = 1_000L
    private const val HALF_SECOND_LESS_ONE_MS = 499L

    /** The six swatches in artboard order; every colour is one of [StoryText.BACKGROUNDS]. */
    val SWATCHES: List<StorySwatch> =
        listOf(
            StorySwatch("Moss", "#3E6B14"),
            StorySwatch("Ocean", "#1F5F8B"),
            StorySwatch("Plum", "#6B3FA0"),
            StorySwatch("Clay", "#B4532A"),
            StorySwatch("Ink", "#1C2226"),
            StorySwatch("Rose", "#A8325E"),
        )

    /** The swatch a new story starts on (the artboard selects the first). */
    val DEFAULT_SWATCH: StorySwatch = SWATCHES.first()

    /** The font a new story starts in. */
    val DEFAULT_FONT: StoryFont = StoryFont.Display

    /** The next font of the "Font style" button: Display, Body, Mono, then back to Display. */
    fun nextFont(font: StoryFont): StoryFont = when (font) {
        StoryFont.Display -> StoryFont.Body
        StoryFont.Body -> StoryFont.Mono
        StoryFont.Mono -> StoryFont.Display
    }

    /** [text] cut to [max] chars (a surrogate pair is never split). */
    fun clamp(
        text: String,
        max: Int,
    ): String {
        if (text.length <= max) return text
        val cut = if (text[max - 1].isHighSurrogate()) max - 1 else max
        return text.substring(0, cut)
    }

    /**
     * Whether Post is enabled: a Text story needs text with something visible in it, a Photo or Video story needs its
     * media picked. A blank body (spaces, newlines) is not a story.
     */
    fun canPost(
        tab: StoryComposeTab,
        text: String,
        hasMedia: Boolean,
    ): Boolean = when (tab) {
        StoryComposeTab.Text -> text.isNotBlank()
        StoryComposeTab.Photo, StoryComposeTab.Video -> hasMedia
    }

    /** Whether Cancel or Back asks "Discard this story?" first: only when something would be lost. */
    fun discardPrompt(hasContent: Boolean): Boolean = hasContent

    /** Null when [input] is an https link with a host (the only link a story carries), else [StoryLinkError]. */
    fun linkError(input: String): StoryLinkError? {
        val url = input.trim()
        val ok = LinkPreview.isHttps(url) && MessageLinks.isOpenable(url)
        return if (ok) null else StoryLinkError.UseHttps
    }

    /**
     * Whether a picked video of [durationMs] fits the limit: whole seconds, rounded half down, at most
     * [VIDEO_MAX_SECONDS]. A container's reported duration runs a few milliseconds past the encoded length, so
     * 30_000 ms is accepted and 31_000 ms refused; 30_500 ms still rounds to 30 s, 30_501 ms to 31 s. An unknown or
     * empty duration is never accepted.
     */
    fun videoAccepted(durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        return (durationMs + HALF_SECOND_LESS_ONE_MS) / MS_PER_SECOND <= VIDEO_MAX_SECONDS
    }
}
