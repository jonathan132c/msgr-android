package app.msgr.android.ui.nav

import app.msgr.core.stories.StoryComposeTab
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.8-ANDROID: the New story route's contract — one pattern with an optional `tab` argument, a builder that
 * names each tab's token, both entries drawn without the tab bar, and every token the builder writes parsing back.
 */
class StoryComposeRouteArgsTest {
    @Test
    fun `the pattern carries one tab argument and the builder fills it with each tab's token`() {
        assertEquals("stories/compose?tab={tab}", MsgrRoutes.STORY_COMPOSE, "the route pattern")
        assertEquals("tab", MsgrRoutes.STORY_COMPOSE_TAB_ARG, "the argument name")
        assertEquals("stories/compose?tab=text", storyComposeRoute(StoryComposeTab.Text), "text")
        assertEquals("stories/compose?tab=photo", storyComposeRoute(StoryComposeTab.Photo), "photo")
        assertEquals("stories/compose?tab=video", storyComposeRoute(StoryComposeTab.Video), "video")
    }

    @Test
    fun `every tab the builder writes parses back to the same tab`() {
        for (tab in StoryComposeTab.entries) {
            val token = storyComposeRoute(tab).substringAfter("tab=")
            assertEquals(tab, StoryComposeTab.parse(token), "round trip of $tab")
        }
    }

    @Test
    fun `the composer and the capture host are full screen without the tab bar`() {
        assertTrue(MsgrRoutes.STORY_COMPOSE in FULL_SCREEN_ROUTES, "STORY_COMPOSE is not full screen")
        assertTrue(MsgrRoutes.STORY_CAPTURE in FULL_SCREEN_ROUTES, "STORY_CAPTURE is not full screen")
    }
}
