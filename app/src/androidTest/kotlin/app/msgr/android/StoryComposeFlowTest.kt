package app.msgr.android

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryComposeTags
import app.msgr.core.content.Content
import app.msgr.core.content.StoryFont
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-23.8-ANDROID AC2, AC6 and the screen's entries, over the production route: the real StoriesRoute and
 * StoryComposeRoute on msgr.db, posting through StoryPublishing to a TLS relay whose requests are kept. An Ocean text
 * story is measured on the canvas, posted, decrypted by Mara and closes to Stories; a failed post keeps the text and a
 * retry sends it; Cancel with text asks first and discards nothing it sent; each of the three entries opens its tab.
 */
@RunWith(AndroidJUnit4::class)
class StoryComposeFlowTest : StoryComposeDeviceTest() {
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun openStories() {
        host()
        awaitStoriesReady()
    }

    private fun openNewTextStory() {
        compose.onNodeWithTag(StoriesTags.NEW_TEXT).performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.TEXT_FIELD)) }
    }

    private fun typeStory() {
        compose.onNodeWithTag(StoryComposeTags.TEXT_FIELD).performTextInput(BODY)
    }

    private fun awaitStories() = awaitRoute(MsgrRoutes.STORIES)

    private fun puts() = relay.requests.count { it.startsWith("PUT /v1/messages/") }

    @Test
    fun anOceanTextStoryIsMeasuredPostedToMaraAndClosesToStories() {
        seedChat(mara, "Mara Okafor")
        openStories()
        openNewTextStory()
        typeStory()

        compose.onNodeWithTag(StoryComposeTags.swatch("Ocean")).performClick()
        repeat(FONT_TAPS) { compose.onNodeWithTag(StoryComposeTags.FONT_BUTTON).performClick() }
        compose.waitForIdle()

        // Measured, not present: the canvas pixel clear of the text, the corner radius and the two buttons is Ocean.
        compose.onNodeWithTag(StoryComposeTags.swatch("Ocean")).assertIsSelected()
        val bitmap = compose.onNodeWithTag(StoryComposeTags.CANVAS).captureToImage().asAndroidBitmap()
        val d = targetContext().resources.displayMetrics.density
        val pixel = bitmap.getPixel((SAMPLE_DP * d).toInt(), (SAMPLE_DP * d).toInt())
        assertTrue("canvas pixel ${Integer.toHexString(pixel)} is not Ocean", channelsNear(pixel, OCEAN, 2))

        tapPost()
        awaitStories()

        val stories = relay.opened(mara).filterIsInstance<Content.Story>()
        assertEquals("stories Mara decrypted", 1, stories.size)
        val text = checkNotNull(stories.single().text) { "the story carried no text" }
        assertEquals("background", "#1F5F8B", text.background)
        assertEquals("font after three taps", StoryFont.Display, text.font)
        assertEquals("body", BODY, text.body)
        assertEquals("envelope types", listOf("story"), relay.envelopeTypes(mara).distinct())
        assertEquals("own stories", 1, ownStories().size)
    }

    @Test
    fun aFailedPostKeepsTheTextAndARetrySendsIt() {
        seedChat(mara, "Mara Okafor")
        openStories()
        openNewTextStory()
        typeStory()
        relay.failMessagePut = true

        tapPost()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.POST_FAILED)) }

        compose.onNodeWithText("Couldn't post. Check your connection.").assertExists()
        compose.onNodeWithText(BODY).assertExists()
        assertEquals("still on the composer", MsgrRoutes.STORY_COMPOSE, route())
        assertEquals("stories saved", 0, ownStories().size)

        relay.failMessagePut = false
        tapPost()
        awaitStories()
        assertEquals("stories Mara decrypted", 1, relay.opened(mara).filterIsInstance<Content.Story>().size)
        assertEquals("own stories", 1, ownStories().size)
    }

    @Test
    fun cancelWithTextAsksFirstKeepEditingKeepsItAndDiscardSendsNothing() {
        seedChat(mara, "Mara Okafor")
        openStories()
        openNewTextStory()
        typeStory()

        compose.onNodeWithTag(StoryComposeTags.CANCEL).performClick()
        compose.onNodeWithText("Discard this story?").assertExists()
        compose.onNodeWithText("Discard").assertExists()
        compose.onNodeWithText("Keep editing").performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { !exists(hasText("Discard this story?")) }
        compose.onNodeWithText(BODY).assertExists()
        assertEquals("still on the composer", MsgrRoutes.STORY_COMPOSE, route())

        compose.onNodeWithTag(StoryComposeTags.CANCEL).performClick()
        compose.onNodeWithText("Discard").performClick()
        awaitStories()
        assertEquals("messages sent", 0, puts())
        assertEquals("own stories", 0, ownStories().size)
    }

    @Test
    fun cancelOnABlankComposerClosesWithoutAsking() {
        openStories()
        openNewTextStory()

        compose.onNodeWithTag(StoryComposeTags.CANCEL).performClick()

        awaitStories()
        assertTrue("a dialog appeared", !exists(hasText("Discard this story?")))
    }

    @Test
    fun theThreeStoriesControlsOpenTheTextPhotoAndTextTabs() {
        pick = { null }
        seedChat(mara, "Mara Okafor")
        openStories()

        compose.onNodeWithTag(StoriesTags.NEW_TEXT).performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        assertEquals("New text story", "text", composeTab())
        compose.onNodeWithTag(StoryComposeTags.CANCEL).performClick()
        awaitStories()
        // Back on the tab, StoriesRoute opens msgr.db again before its controls act.
        awaitStoriesReady()

        compose.onNodeWithTag(StoriesTags.NEW_PHOTO).performClick()
        compose.onNodeWithText("Photos").performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        assertEquals("New photo story", "photo", composeTab())
        compose.waitUntil(ASYNC_TIMEOUT_MS) { picker.requests.isNotEmpty() }
        assertEquals(
            "the photo picker's media type",
            ActivityResultContracts.PickVisualMedia.ImageOnly,
            picker.requests.first().mediaType,
        )
        compose.onNodeWithTag(StoryComposeTags.CANCEL).performClick()
        awaitStories()
        // The My story card is drawn once the reopened tab has read its rows.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoriesTags.MY_STORY)) }

        compose.onNodeWithTag(StoriesTags.MY_STORY).performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        assertEquals("My story", "text", composeTab())
    }

    private companion object {
        const val BODY = "Moving day is Sunday. Pizza for anyone with a dolly."
        const val FONT_TAPS = 3
        const val SAMPLE_DP = 40
        val OCEAN = 0xFF1F5F8B.toInt()
    }
}
