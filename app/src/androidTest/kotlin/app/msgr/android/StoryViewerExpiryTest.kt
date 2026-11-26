package app.msgr.android

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.stories.StoryViewerTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class StoryViewerExpiryTest : StoryViewerDeviceTest() {
    @Test
    fun wallExpirySkipsAndClosesEvenWhilePausedAndReducedMotionIsOn() {
        scale.set("0")
        val stories = viewerStories(now).mapIndexed { index, story ->
            story.copy(viewed = false, expiresAt = now + (index + 1) * 1000L)
        }
        show(stories, clock = { now + compose.mainClock.currentTime })
        compose.onNode(hasContentDescription("Pause")).performClick()
        step(32)
        step(1000 - compose.mainClock.currentTime)
        assertEquals("expired current was not skipped", stories[1].timestamp, frame.get()?.identity?.timestamp)
        step(2000)
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            closed.get() == 1
        }
        assertEquals("all expired close callback", 1, closed.get())
    }

    @Test
    fun expiryDismissesLinkConfirmationAndResumesFollowingStoryWithoutLink() {
        assertLinkConfirmationIsReleasedOnExpiry(null)
    }

    @Test
    fun expiryDismissesLinkConfirmationAndResumesFollowingStoryWithDifferentLink() {
        assertLinkConfirmationIsReleasedOnExpiry("https://example.net/next")
    }

    private fun assertLinkConfirmationIsReleasedOnExpiry(nextUrl: String?) {
        val stories = viewerStories(now).drop(1).mapIndexed { index, story ->
            if (index == 0) {
                story.copy(linkUrl = "https://example.org/garden", expiresAt = now + 1000)
            } else {
                story.copy(linkUrl = nextUrl)
            }
        }
        val wallTime = AtomicLong(now)
        show(stories, clock = wallTime::get)
        compose.onNode(hasTestTag(StoryViewerTags.LINK)).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(hasText("Open example.org?")).fetchSemanticsNodes().isNotEmpty()
        }
        val stoppedProgress = checkNotNull(frame.get()).progress
        wallTime.set(now + 999)
        step(200)
        assertEquals("confirmation did not pause playback", stoppedProgress, checkNotNull(frame.get()).progress, 0f)
        assertEquals("expired before its boundary", stories[0].timestamp, frame.get()?.identity?.timestamp)
        wallTime.set(now + 1000)
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            frame.get()?.let { it.identity.timestamp == stories[1].timestamp && it.started } == true
        }
        compose.onNode(hasText("Open example.org?")).assertDoesNotExist()
        val resumedProgress = checkNotNull(frame.get()).progress
        step(1000)
        assertEquals("following story advanced early", stories[1].timestamp, frame.get()?.identity?.timestamp)
        assertTrue("removed confirmation kept playback paused", checkNotNull(frame.get()).progress > resumedProgress)
    }
}
