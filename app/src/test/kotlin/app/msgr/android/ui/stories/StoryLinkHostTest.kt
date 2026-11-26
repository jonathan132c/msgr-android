package app.msgr.android.ui.stories

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StoryLinkHostTest {
    @Test
    fun `an openable https link shows its host`() {
        assertEquals("example.org", storyLinkHost("https://example.org/rally"), "host")
    }

    @Test
    fun `a link java net URI cannot parse shows no chip instead of throwing`() {
        // MessageLinks accepts '%', '[' and ']', so these pass isOpenable; URI(url) throws URISyntaxException.
        assertEquals(null, storyLinkHost("https://example.org/%zz"), "malformed escape")
        assertEquals(null, storyLinkHost("https://example.org/a[b]"), "unescaped brackets")
    }

    @Test
    fun `a non https or non openable link shows no chip`() {
        assertEquals(null, storyLinkHost("http://example.org/"), "http")
        assertEquals(null, storyLinkHost("javascript:alert(1)"), "script")
    }
}
