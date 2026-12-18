package app.msgr.android.ui.stories

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.msgr.android.messaging.StoryMediaInput
import app.msgr.core.stories.Audience
import app.msgr.core.stories.StoryComposeRules
import app.msgr.core.stories.StoryComposeTab
import app.msgr.core.stories.StoryLinkError

/**
 * Everything the New story screen holds while it is open (MSGR-23.8-ANDROID), as plain values: the tab, the text and
 * its look, the link, the picked photo and video, the caption, the audience and the posting state. Not saveable on
 * purpose — a draft story never enters the instance-state bundle. Every rule it applies is [StoryComposeRules]'s.
 *
 * [beginPost] is the ONE door to a post: a second tap while one is running (or on a screen that cannot post) is
 * refused, so a double tap posts once; a failed post keeps every value, so a retry sends the same story.
 */
// detekt TooManyFunctions: one small mutator per control on the screen, so every rule stays in one holder.
@Suppress("TooManyFunctions")
class StoryComposeState(
    initialTab: StoryComposeTab = StoryComposeTab.Text,
    capture: StoryMediaInput.Capture? = null,
) {
    var tab by mutableStateOf(initialTab)
        private set

    var text by mutableStateOf("")
        private set

    var swatchHex by mutableStateOf(StoryComposeRules.DEFAULT_SWATCH.hex)
        private set

    var font by mutableStateOf(StoryComposeRules.DEFAULT_FONT)
        private set

    var link by mutableStateOf<String?>(null)
        private set

    var photo by mutableStateOf<StoryMediaInput?>(if (initialTab == StoryComposeTab.Photo) capture else null)
        private set

    var video by mutableStateOf<StoryMediaInput?>(if (initialTab == StoryComposeTab.Video) capture else null)
        private set

    var caption by mutableStateOf("")
        private set

    var audience by mutableStateOf<Audience>(Audience.MyStory)
        private set

    var posting by mutableStateOf(false)
        private set

    var failed by mutableStateOf(false)
        private set

    var videoTooLong by mutableStateOf(false)
        private set

    /** The media of the tab on screen: null on Text, the picked photo or video otherwise. */
    val media: StoryMediaInput?
        get() = when (tab) {
            StoryComposeTab.Text -> null
            StoryComposeTab.Photo -> photo
            StoryComposeTab.Video -> video
        }

    /** True when Cancel or Back would lose something the user made. */
    val hasContent: Boolean
        get() = text.isNotBlank() || link != null || photo != null || video != null || caption.isNotBlank()

    /** Whether Post is enabled now: the tab's rule, and no post already running. */
    val canPost: Boolean
        get() = !posting && StoryComposeRules.canPost(tab, text, media != null)

    /** Whether leaving asks "Discard this story?" first. */
    val asksBeforeLeaving: Boolean
        get() = StoryComposeRules.discardPrompt(hasContent)

    fun selectTab(value: StoryComposeTab) {
        tab = value
    }

    fun editText(value: String) {
        text = StoryComposeRules.clamp(value, StoryComposeRules.TEXT_MAX)
    }

    fun editCaption(value: String) {
        caption = StoryComposeRules.clamp(value, StoryComposeRules.CAPTION_MAX)
    }

    /** Font style: the next face in Display, Body, Mono order. */
    fun cycleFont() {
        font = StoryComposeRules.nextFont(font)
    }

    fun selectSwatch(hex: String) {
        swatchHex = hex
    }

    fun selectAudience(value: Audience) {
        audience = value
    }

    /** Sets the link when [input] is an https link with a host (trimmed); otherwise changes nothing and says why. */
    fun setLink(input: String): StoryLinkError? {
        val error = StoryComposeRules.linkError(input)
        if (error == null) link = input.trim()
        return error
    }

    fun clearLink() {
        link = null
    }

    fun pickPhoto(input: StoryMediaInput) {
        photo = input
    }

    /** A picked video that fits the limit replaces the last one; one that is too long is refused and cleared. */
    fun pickVideo(
        input: StoryMediaInput,
        durationMs: Long?,
    ) {
        val fits = durationMs != null && StoryComposeRules.videoAccepted(durationMs)
        video = if (fits) input else null
        videoTooLong = !fits
    }

    /** The one door to Post: true when this call started a post, false when none may start. */
    fun beginPost(): Boolean {
        if (!canPost) return false
        posting = true
        failed = false
        return true
    }

    /** A post ended: every value stays, so a failed one can be retried as it was. */
    fun endPost(succeeded: Boolean) {
        posting = false
        failed = !succeeded
    }
}
