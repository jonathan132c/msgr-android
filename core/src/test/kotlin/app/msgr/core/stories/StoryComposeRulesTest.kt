package app.msgr.core.stories

import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.8-ANDROID AC2 (font order), AC5 (the 30 s video boundary) and AC6 (blank Post, discard prompt) as pure rules,
 * plus the swatch, cap, link and route-token rules the New story screen renders.
 */
class StoryComposeRulesTest {
    @Test
    fun `Font style cycles Display then Body then Mono then Display`() {
        val order = generateSequence(StoryComposeRules.DEFAULT_FONT) { StoryComposeRules.nextFont(it) }.take(5).toList()

        assertEquals(
            listOf(StoryFont.Display, StoryFont.Body, StoryFont.Mono, StoryFont.Display, StoryFont.Body),
            order,
            "the cycle from the default font",
        )
    }

    @Test
    fun `the six named swatches are the six story backgrounds, Moss first and the default`() {
        val swatches = StoryComposeRules.SWATCHES

        assertEquals(listOf("Moss", "Ocean", "Plum", "Clay", "Ink", "Rose"), swatches.map { it.name }, "names")
        assertEquals(StoryText.BACKGROUNDS, swatches.map { it.hex }, "colours, in the wire enum's order")
        assertEquals("#3E6B14", StoryComposeRules.DEFAULT_SWATCH.hex, "the default swatch")
        assertEquals("#1F5F8B", swatches.single { it.name == "Ocean" }.hex, "Ocean")
    }

    @Test
    fun `a 31 s video is refused and a 30 s one accepted`() {
        assertFalse(StoryComposeRules.videoAccepted(31_000), "31 s")
        assertTrue(StoryComposeRules.videoAccepted(30_000), "30 s")
    }

    @Test
    fun `the limit rounds to whole seconds, half down, so a container's few extra ms still pass`() {
        assertTrue(StoryComposeRules.videoAccepted(30_033), "30.033 s")
        assertTrue(StoryComposeRules.videoAccepted(30_500), "30.500 s rounds down to 30")
        assertFalse(StoryComposeRules.videoAccepted(30_501), "30.501 s rounds up to 31")
        assertTrue(StoryComposeRules.videoAccepted(1), "a one ms clip")
    }

    @Test
    fun `an unknown or empty duration is never accepted`() {
        assertFalse(StoryComposeRules.videoAccepted(0), "0 ms")
        assertFalse(StoryComposeRules.videoAccepted(-1), "-1 ms")
    }

    @Test
    fun `Post is disabled for an empty or whitespace text and enabled for any visible text`() {
        val text = StoryComposeTab.Text
        assertFalse(StoryComposeRules.canPost(text, "", hasMedia = false), "empty")
        assertFalse(StoryComposeRules.canPost(text, "   \n ", hasMedia = false), "whitespace")
        assertTrue(StoryComposeRules.canPost(text, "x", hasMedia = false), "x")
        assertFalse(StoryComposeRules.canPost(text, "", hasMedia = true), "media does not make a blank text a story")
    }

    @Test
    fun `a photo or video story needs its media and not text`() {
        for (tab in listOf(StoryComposeTab.Photo, StoryComposeTab.Video)) {
            assertFalse(StoryComposeRules.canPost(tab, "caption only", hasMedia = false), "$tab without media")
            assertTrue(StoryComposeRules.canPost(tab, "", hasMedia = true), "$tab with media")
        }
    }

    @Test
    fun `Cancel asks to discard only when there is content`() {
        assertTrue(StoryComposeRules.discardPrompt(true), "with content")
        assertFalse(StoryComposeRules.discardPrompt(false), "without content")
    }

    @Test
    fun `the caps clamp text to 700 and a caption to 200 without splitting an emoji`() {
        assertEquals(700, StoryComposeRules.clamp("a".repeat(900), StoryComposeRules.TEXT_MAX).length, "text")
        assertEquals(200, StoryComposeRules.clamp("a".repeat(201), StoryComposeRules.CAPTION_MAX).length, "caption")
        assertEquals("abc", StoryComposeRules.clamp("abc", StoryComposeRules.CAPTION_MAX), "short text is untouched")
        val clamped = StoryComposeRules.clamp("a".repeat(199) + "😀", StoryComposeRules.CAPTION_MAX)
        assertEquals(199, clamped.length, "the pair that would straddle the cap is dropped whole")
    }

    @Test
    fun `a link must be https with a host`() {
        assertNull(StoryComposeRules.linkError("https://example.com/moving"), "an https link")
        assertNull(StoryComposeRules.linkError("  https://example.com  "), "padding is trimmed")
        val refused = listOf("http://example.com", "example.com", "https://", "ftp://example.com", "javascript:x", "")
        for (bad in refused) {
            assertEquals(StoryLinkError.UseHttps, StoryComposeRules.linkError(bad), "refused: '$bad'")
        }
    }

    @Test
    fun `the tab token parses exactly and an unknown token is null, never a default`() {
        assertEquals(StoryComposeTab.Text, StoryComposeTab.parse("text"))
        assertEquals(StoryComposeTab.Photo, StoryComposeTab.parse("photo"))
        assertEquals(StoryComposeTab.Video, StoryComposeTab.parse("video"))
        assertNull(StoryComposeTab.parse("Text"), "case matters")
        assertNull(StoryComposeTab.parse("gif"), "unknown")
        assertNull(StoryComposeTab.parse(null), "absent")
    }
}
