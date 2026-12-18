package app.msgr.android.ui.stories

import app.msgr.android.messaging.StoryMediaInput
import app.msgr.core.content.StoryFont
import app.msgr.core.stories.Audience
import app.msgr.core.stories.StoryComposeTab
import app.msgr.core.stories.StoryLinkError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.8-ANDROID: the New story screen's state over plain values — the one door to Post (a double tap posts once),
 * a failed post keeping every value, Post's gate per tab, the discard prompt, the link and video rules it applies.
 */
class StoryComposeStateTest {
    private val clip = StoryMediaInput.Capture("capture-id")

    @Test
    fun `Post is disabled on a fresh text tab and enabled once there is visible text`() {
        val state = StoryComposeState()

        assertFalse(state.canPost, "a fresh composer can post")
        state.editText("   ")
        assertFalse(state.canPost, "whitespace can post")
        state.editText("Moving day")
        assertTrue(state.canPost, "visible text cannot post")
    }

    @Test
    fun `a second tap while a post is running starts nothing, so a double tap posts once`() {
        val state = StoryComposeState().also { it.editText("hi") }

        val first = state.beginPost()
        val second = state.beginPost()

        assertTrue(first, "the first tap did not start a post")
        assertFalse(second, "a second tap started another post")
        assertTrue(state.posting, "posting")
        assertFalse(state.canPost, "Post stays disabled while posting")
    }

    @Test
    fun `a failed post keeps the text, tab, look and audience and can be retried`() {
        val state = StoryComposeState().also {
            it.editText("hi")
            it.selectSwatch("#1F5F8B")
            it.cycleFont()
            it.selectAudience(Audience.CustomList("close"))
        }
        state.beginPost()

        state.endPost(succeeded = false)

        assertTrue(state.failed, "failed flag")
        assertFalse(state.posting, "still posting")
        assertEquals("hi", state.text, "text after a failure")
        assertEquals("#1F5F8B", state.swatchHex, "swatch")
        assertEquals(StoryFont.Body, state.font, "font")
        assertEquals(Audience.CustomList("close"), state.audience, "audience")
        assertTrue(state.beginPost(), "the retry was refused")
        assertFalse(state.failed, "the retry clears the failure")
    }

    @Test
    fun `Font style cycles Display Body Mono Display`() {
        val state = StoryComposeState()

        val seen = List(4) { state.cycleFont().let { state.font } }

        assertEquals(listOf(StoryFont.Body, StoryFont.Mono, StoryFont.Display, StoryFont.Body), seen, "fonts")
    }

    @Test
    fun `text is clamped to 700 and a caption to 200`() {
        val state = StoryComposeState()

        state.editText("a".repeat(900))
        state.editCaption("b".repeat(300))

        assertEquals(700, state.text.length, "text length")
        assertEquals(200, state.caption.length, "caption length")
    }

    @Test
    fun `a photo tab posts only with a picked photo and a video tab only with a clip that fits`() {
        val photo = StoryComposeState(StoryComposeTab.Photo)
        assertFalse(photo.canPost, "no photo yet")
        photo.pickPhoto(clip)
        assertTrue(photo.canPost, "photo picked")

        val video = StoryComposeState(StoryComposeTab.Video)
        video.pickVideo(clip, durationMs = 31_000)
        assertFalse(video.canPost, "a 31 s video can post")
        assertTrue(video.videoTooLong, "the limit message")
        assertNull(video.media, "the refused clip stayed picked")
        video.pickVideo(clip, durationMs = 30_000)
        assertTrue(video.canPost, "a 30 s video cannot post")
        assertFalse(video.videoTooLong, "the limit message stayed")
        video.pickVideo(clip, durationMs = null)
        assertFalse(video.canPost, "a video of unknown length can post")
    }

    @Test
    fun `leaving asks only when something was typed, linked or picked`() {
        val state = StoryComposeState()
        assertFalse(state.asksBeforeLeaving, "a blank composer asks")

        state.editText("x")
        assertTrue(state.asksBeforeLeaving, "typed text does not ask")
        state.editText("")
        assertFalse(state.asksBeforeLeaving, "emptied text asks")
        state.setLink("https://example.com")
        assertTrue(state.asksBeforeLeaving, "a link does not ask")
    }

    @Test
    fun `an https link is kept, anything else refused with Use an https link and nothing changes`() {
        val state = StoryComposeState()

        assertNull(state.setLink(" https://example.com/moving "), "a valid link was refused")
        assertEquals("https://example.com/moving", state.link, "the stored link is trimmed")
        assertEquals(StoryLinkError.UseHttps, state.setLink("http://example.com"), "an http link")
        assertEquals("https://example.com/moving", state.link, "a refused entry replaced the link")
        state.clearLink()
        assertNull(state.link, "the link after Remove")
    }

    @Test
    fun `switching tabs keeps the text and each tab keeps its own media`() {
        val state = StoryComposeState()
        state.editText("kept")
        state.pickPhoto(StoryMediaInput.Capture("photo-id"))

        state.selectTab(StoryComposeTab.Photo)
        assertTrue(state.media != null, "the photo tab lost its photo")
        state.selectTab(StoryComposeTab.Video)
        assertNull(state.media, "the video tab shows the photo")
        state.selectTab(StoryComposeTab.Text)

        assertEquals("kept", state.text, "text after the round trip")
    }

    @Test
    fun `a capture preloads into the tab it belongs to`() {
        assertEquals(clip, StoryComposeState(StoryComposeTab.Photo, clip).media, "capture as photo")
        assertEquals(clip, StoryComposeState(StoryComposeTab.Video, clip).media, "capture as video")
        assertNull(StoryComposeState(StoryComposeTab.Text, clip).media, "the text tab has no media")
    }
}
