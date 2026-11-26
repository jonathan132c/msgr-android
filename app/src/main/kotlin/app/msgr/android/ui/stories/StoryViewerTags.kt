package app.msgr.android.ui.stories

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import app.msgr.android.BuildConfig
import app.msgr.core.content.StoryFont
import app.msgr.core.stories.StoryIdentity

/** Stable screen nodes; progress bars intentionally have no semantics or test tags. */
object StoryViewerTags {
    const val ROOT = "storyViewer.root"
    const val STAGE = "storyViewer.stage"
    const val POSITION = "storyViewer.position"
    const val AVATAR = "storyViewer.avatar"
    const val PHOTO = "storyViewer.photo"
    const val FAILURE = "storyViewer.failure"
    const val LINK = "storyViewer.link"

    /** MSGR-23.5-ANDROID: the reply bar, its field and the field's placeholder. */
    const val REPLY_BAR = "storyViewer.replyBar"
    const val REPLY_FIELD = "storyViewer.replyField"
    const val REPLY_PLACEHOLDER = "storyViewer.replyPlaceholder"

    /** MSGR-23.5-ANDROID: the React [emoji] button. */
    fun react(emoji: String): String = "storyViewer.react.$emoji"
}

/** Debug-only observation of committed playback/layout, for bounded held-clock tests without accessible bars. */
internal object StoryViewerProbe {
    var onFrame: ((StoryViewerFrame) -> Unit)? = null
    var onBars: ((List<Rect>) -> Unit)? = null
    var onTextLayout: ((StoryFont, TextLayoutResult) -> Unit)? = null

    /** MSGR-11.187-ANDROID: each composition of the viewer's stage, so a test can count what a keystroke recomposes. */
    var onStageComposed: (() -> Unit)? = null

    fun frame(frame: StoryViewerFrame) {
        if (BuildConfig.DEBUG) onFrame?.invoke(frame)
    }

    /** Whether [bars] has a listener: release builds and unobserved debug runs never build the bar list. */
    val wantsBars: Boolean get() = BuildConfig.DEBUG && onBars != null

    fun bars(bars: List<Rect>) {
        if (BuildConfig.DEBUG) onBars?.invoke(bars)
    }

    fun textLayout(font: StoryFont, result: TextLayoutResult) {
        if (BuildConfig.DEBUG) onTextLayout?.invoke(font, result)
    }

    fun stageComposed() {
        if (BuildConfig.DEBUG) onStageComposed?.invoke()
    }
}

/** Observed only in debug tests, never persisted or logged. */
data class StoryViewerFrame(
    val identity: StoryIdentity,
    val progress: Float,
    val held: Boolean,
    val paused: Boolean,
    val started: Boolean,
)
