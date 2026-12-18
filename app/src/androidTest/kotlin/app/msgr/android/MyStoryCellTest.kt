package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryComposeTags
import app.msgr.android.ui.stories.StoryViewerTags
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-23.18-ANDROID: the Stories tab's My story cell over the production route and the real msgr.db, with every story
 * posted through the production publishing path. Waits are on the signals themselves (a preview's pixel colour, a node,
 * a navigation destination), never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class MyStoryCellTest : MyStoryDeviceTest() {
    @Test
    fun anActiveStoryShowsTheNewestPreviewACircularAccentRingAndNoPlus() {
        seedStoryAudience(peer)
        postOwnPhoto(STORY_RED)
        postOwnPhoto(STORY_BLUE)
        assertOwnStoryCount(2)
        host()

        // The preview decodes off the main thread: wait for the newest story's colour at the centre of the image.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { imageExists() && channelsNear(centrePixel(), STORY_BLUE) }
        assertFalse("the older story's colour is the preview", channelsNear(centrePixel(), STORY_RED))

        // A circle: the ring colour on all eight compass points of the ring's mid-line, the 45 degree ones included
        // (a rounded square would miss them), and not on the gap between the ring and the preview.
        val bitmap = image().bitmap()
        val centre = bitmap.width / 2f
        val ring = ringSamples(bitmap, centre, centre, RING_MIDLINE_DP)
        assertTrue("ring samples ${ring.map { Integer.toHexString(it) }}", ring.all { channelsNear(it, accent(), RING_SLACK) })
        val gap = ringSamples(bitmap, centre, centre, GAP_DP)
        assertTrue("gap samples ${gap.map { Integer.toHexString(it) }}", gap.none { channelsNear(it, accent(), RING_SLACK) })

        assertFalse("the plus badge is still drawn", plusExists())
        assertTrue("no avatar target", imageExists())
    }

    @Test
    fun noActiveStoryShowsThePlusAndNoActiveRingAndOpensTheComposer() {
        seedStoryAudience(peer)
        host()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { plusExists() }
        assertFalse("an avatar target without a story", imageExists())

        val d = density()
        val card = card().fetchSemanticsNode().boundsInRoot
        // The avatar: 56dp at the card's 8dp / 10dp padding. The plus sits on its bottom-left corner (the criterion).
        val avatarLeft = card.left + AVATAR_INSET_X_DP * d
        val avatarTop = card.top + AVATAR_INSET_Y_DP * d
        val avatarSize = AVATAR_DP * d
        val plus = plus().fetchSemanticsNode().boundsInRoot
        assertTrue("plus centre ${plus.center} is not in the avatar's bottom quadrant", plus.center.y > avatarTop + avatarSize / 2)
        assertTrue("plus centre ${plus.center} is not on the avatar's left side", plus.center.x < avatarLeft + avatarSize / 2)
        assertEquals("plus overhangs the left corner by its 4dp offset", avatarLeft - BADGE_OFFSET_DP * d, plus.left, 1.5f)
        assertEquals("plus overhangs the bottom corner by its 4dp offset", avatarTop + avatarSize + BADGE_OFFSET_DP * d, plus.bottom, 1.5f)

        // No accent ring: the dashed placeholder only.
        val bitmap = card().bitmap()
        val cx = (AVATAR_INSET_X_DP + AVATAR_DP / 2) * d
        val cy = (AVATAR_INSET_Y_DP + AVATAR_DP / 2) * d
        // The 135 degree point (bottom-left) lies on the plus badge, which is accent by design: leave it out.
        val samples = ringSamples(bitmap, cx, cy, RING_MIDLINE_DP).filterIndexed { index, _ -> COMPASS[index] != BADGE_DEGREES }
        assertEquals("compass points off the badge", COMPASS.size - 1, samples.size)
        assertTrue("accent on the placeholder ring ${samples.map { Integer.toHexString(it) }}", samples.none { channelsNear(it, accent(), RING_SLACK) })

        compose.onNode(hasTestTag(StoriesTags.MY_STORY)).performClick()
        // MSGR-23.8-ANDROID: the card opens the New story screen on its Text tab; no picker is asked for.
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        assertEquals("tab argument", "text", composeTab())
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.SEND_TO)) }
        assertEquals("picker requests", 0, picker.requests.size)
    }

    @Test
    fun theCellReturnsToThePlusWhenTheLastStoryExpires() {
        seedStoryAudience(peer)
        postOwnPhoto(STORY_RED)
        val story = ownStories().single()
        host()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { imageExists() && !plusExists() }

        // The timer's own path: the runner deletes what is due at its clock, the table re-emits.
        StoryExpiryRunner.clock = { story.expiresAt }
        runBlocking { StoryExpiryRunner.expireNow(targetContext()) }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { !imageExists() && plusExists() }
        assertOwnStoryCount(0)
    }

    @Test
    fun theCellReturnsToThePlusWhenTheLastStoryIsDeleted() {
        seedStoryAudience(peer)
        postOwnPhoto(STORY_RED)
        val story = ownStories().single()
        host()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { imageExists() && !plusExists() }

        runBlocking {
            withContext(MsgrDb.dispatcher) { check(MsgrDb.get(targetContext()).stories.delete(story.authorAci, story.timestamp)) }
        }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { !imageExists() && plusExists() }
        assertOwnStoryCount(0)
    }

    @Test
    fun aTapOutsideTheImageOpensTheComposerNotTheViewer() {
        seedStoryAudience(peer)
        postOwnPhoto(STORY_RED)
        host()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { imageExists() }

        val d = density()
        val card = card().fetchSemanticsNode().boundsInRoot
        val image = image().fetchSemanticsNode().boundsInRoot
        val tap = Offset(card.width - TAP_FROM_END_DP * d, card.height / 2)
        assertTrue("the tap point ${card.topLeft + tap} lies on the image $image", card.topLeft.x + tap.x > image.right)

        compose.onNode(hasTestTag(StoriesTags.MY_STORY)).performTouchInput { click(tap) }
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.SEND_TO)) }
        assertFalse("the viewer opened", exists(hasTestTag(StoryViewerTags.ROOT)))
        assertEquals("destination", MsgrRoutes.STORY_COMPOSE, route())
        assertEquals("tab argument", "text", composeTab())
    }

    private fun centrePixel(): Int {
        val bitmap = image().bitmap()
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        /** The avatar is 56dp; the ring is 2.5dp wide, so its mid-line is 28 - 1.25dp from the centre. */
        const val RING_MIDLINE_DP = 26.75f

        /** Between the ring's inner edge (25.5dp) and the preview's edge (23dp). */
        const val GAP_DP = 24.25f
        const val RING_SLACK = 40
        const val AVATAR_DP = 56f
        const val AVATAR_INSET_X_DP = 8f
        const val AVATAR_INSET_Y_DP = 10f
        const val BADGE_OFFSET_DP = 4f
        const val BADGE_DEGREES = 135
        const val TAP_FROM_END_DP = 16f
    }
}
