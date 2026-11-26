package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoryViewerNavigationTest : StoryViewerDeviceTest() {
    @Test
    fun finishingMaraUsesCapturedTabOrderAndFinishingLastRowClosesOnce() {
        val group = viewerStories(now).first().copy(
            authorAci = "another-author",
            timestamp = now - 4 * HOUR_MS,
            groupId = VIEWER_GROUP,
            viewed = false,
        )
        show(viewerStories(now) + group)
        // Each advance's next clock starts a frame or two after the 5 s boundary, so two boundaries in one exact step
        // can land short of the second advance. Bracket below it, then wait on the row's own title (bounded).
        step(9_800)
        compose.onNode(hasText("2 h ago · 3 of 3")).assertExists()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(hasText("Tenants Union")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText("4 h ago · 1 of 1")).assertExists()
        step(5000)
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            closed.get() == 1
        }
        assertEquals("completion delivered once", 1, closed.get())
    }

    @Test
    fun goToChatResolvesPeerAciToADifferentConversationId() {
        show()
        compose.onNode(hasContentDescription("More options")).performClick()
        step(32)
        compose.onNode(hasText("Go to chat")).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            chat.get() != null
        }
        assertEquals("resolved direct conversation", VIEWER_CHAT, chat.get())
        assertEquals("Go to chat also emitted natural close", 0, closed.get())
    }

    @Test
    fun groupGoToChatUsesTheGroupConversationInsteadOfThePostingAuthor() {
        val story = viewerStories(now)[1].copy(authorAci = "another-author", groupId = VIEWER_GROUP)
        show(listOf(story), rowId = VIEWER_GROUP)
        compose.onNode(hasText("Tenants Union")).assertExists()
        compose.onNode(hasContentDescription("More options")).performClick()
        step(32)
        compose.onNode(hasText("Go to chat")).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            chat.get() != null
        }
        assertEquals("group conversation", VIEWER_GROUP, chat.get())
    }

    @Test
    fun downwardSwipeClosesWithoutAdvancingAnotherStory() {
        show()
        val selected = frame.get()?.identity
        stage().performTouchInput { swipeDown(startY = height / 3f, endY = height * 0.8f) }
        step(32)
        assertEquals("swipe dismissal", 1, closed.get())
        assertEquals("dismissal advanced a story", selected, frame.get()?.identity)
    }

    @Test
    fun aRightTapThenLeftTapUsesTheMeasuredStageThirds() {
        show()
        stage().performTouchInput { click(Offset(width * 0.8f, height / 2f)) }
        step(32)
        compose.onNode(hasText("2 h ago · 3 of 3")).assertExists()
        stage().performTouchInput { click(Offset(width / 6f, height / 2f)) }
        step(32)
        compose.onNode(hasText("2 h ago · 2 of 3")).assertExists()
    }

    @Test
    fun systemBackClosesWithoutNaturalCompletion() {
        show()
        val selected = frame.get()?.identity
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        step(32)
        assertEquals("Back dismissal", 1, closed.get())
        assertEquals("Back advanced another story", selected, frame.get()?.identity)
    }
}
