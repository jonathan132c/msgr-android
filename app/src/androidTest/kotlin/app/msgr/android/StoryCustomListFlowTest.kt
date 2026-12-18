package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryComposeTags
import app.msgr.core.content.Content
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-23.8-ANDROID AC4 over the production route: New custom list from the composer's Send to card, a list named
 * "Close friends" holding Mara and Jonas from Recent chats, saved into msgr.db's story_lists and selected; a story
 * posted to it reaches exactly those two — never Dad — each envelope typed `story`.
 */
@RunWith(AndroidJUnit4::class)
class StoryCustomListFlowTest : StoryComposeDeviceTest() {
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aCloseFriendsListIsSavedSelectedAndTheStoryReachesExactlyItsTwoPeople() {
        seedChat(mara, "Mara Okafor")
        seedChat(jonas, "Jonas Weber")
        seedChat(dad, "Dad")
        host()
        awaitStoriesReady()
        compose.onNodeWithTag(StoriesTags.NEW_TEXT).performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.TEXT_FIELD)) }
        compose.onNodeWithTag(StoryComposeTags.TEXT_FIELD).performTextInput("Dinner at mine on Friday")

        // Below the viewport with three chats in Send to and the keyboard up: scroll it in before the tap.
        compose.onNodeWithTag(StoryComposeTags.NEW_LIST).performScrollTo().performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.LIST_PICKER)) }
        compose.onNodeWithTag(StoryComposeTags.LIST_NAME).performTextInput("Close friends")
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasText("Mara Okafor")) }
        compose.onNodeWithText("Mara Okafor").performClick()
        compose.onNodeWithText("Jonas Weber").performClick()
        compose.onNodeWithTag(StoryComposeTags.LIST_SAVE).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.SEND_TO)) }

        // Row clause: the list reads "Close friends" / "Custom list · 2 people" and is the selected row.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasText("Close friends", substring = true)) }
        compose.onNodeWithText("Custom list · 2 people", substring = true).assertExists()
        val saved = runBlocking { MsgrDb.get(targetContext()).storyLists.listsAsync() }
        assertEquals("stored lists", 1, saved.size)
        compose.onNodeWithTag(StoryComposeTags.audience("list-${saved.single().id}")).assertIsSelected()

        // Storage clause: the row in msgr.db holds exactly those two acis, under that name.
        assertEquals("stored name", "Close friends", saved.single().name)
        assertEquals("stored acis", listOf(mara.aci, jonas.aci), saved.single().acis)

        // Delivery clause: the PUTs go to Mara and Jonas only.
        tapPost()
        awaitRoute(MsgrRoutes.STORIES)
        assertEquals("addressed", setOf(mara.aci, jonas.aci), relay.addressed().toSet())
        assertTrue("Dad was sent a message", relay.bodiesTo(dad).isEmpty())
        listOf(mara, jonas).forEach { peer ->
            assertEquals("${peer.aci}'s envelope types", listOf("story"), relay.envelopeTypes(peer).distinct())
            assertEquals("${peer.aci}'s stories", 1, relay.opened(peer).filterIsInstance<Content.Story>().size)
        }
    }
}
