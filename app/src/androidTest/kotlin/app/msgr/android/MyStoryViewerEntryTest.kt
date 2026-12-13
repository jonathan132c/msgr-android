package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.nav.ShellTags
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryViewerFrame
import app.msgr.android.ui.stories.StoryViewerProbe
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryViewer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * MSGR-23.18-ANDROID AC3 through the real MainActivity: two posted, still active stories; a tap on the My story cell's
 * profile image opens the viewer on them, and its timer plays them oldest first, as a recipient would see them. The
 * clock is held, so every step is a named signal (a frame that started, an identity, a pixel colour), not a sleep.
 */
@RunWith(AndroidJUnit4::class)
class MyStoryViewerEntryTest {
    private val peer = Peer()
    private val relay = ShareRelay(peer)
    private val compose = createEmptyComposeRule()
    private val scale = AnimatorScaleRule()
    private val frame = AtomicReference<StoryViewerFrame?>()
    private val started = CopyOnWriteArrayList<StoryViewerFrame>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule())
        .around(SeededCredentialsRule())
        .around(relay.mailbox)
        .around(FreshSettingsRule())
        .around(FreshStoryFilesRule())
        .around(FreshAttachmentsRule())
        .around(scale)
        .around(compose)

    @After
    fun restoreSeams() {
        StoryViewerProbe.onFrame = null
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    @Test
    fun tappingTheImagePlaysOwnStoriesInRecipientOrder() {
        scale.set("1")
        seedStoryAudience(peer)
        postOwnPhoto(STORY_RED)
        postOwnPhoto(STORY_BLUE)
        val own = ownStories()
        assertEquals("posted stories", 2, own.size)
        val self = checkNotNull(DeviceCredentialStore.get(targetContext()).load()).aci
        StoryViewerProbe.onFrame = { next ->
            frame.set(next)
            if (next.started && started.none { it.identity == next.identity }) started += next
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(tabNode("Stories"))
            compose.onNode(tabNode("Stories")).performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { existsUnmerged(image) }
            // Hold the clock before the viewer's per-frame playback starts, as the entry regression does.
            compose.mainClock.autoAdvance = false
            compose.onNode(image, useUnmergedTree = true).performClick()
            awaitFrames { exists(hasTestTag(StoryViewerTags.ROOT)) && frame.get()?.started == true }
            assertTrue("the shell's tab bar is still there", !exists(hasTestTag(ShellTags.TAB_BAR)))

            assertEquals("first story", own[0].timestamp, frame.get()?.identity?.timestamp)
            assertEquals("author", self, frame.get()?.identity?.authorAci)
            assertTrue("header position", exists(hasText("1 of 2", substring = true)))
            awaitFrames { channelsNear(stagePixel(), STORY_RED) }

            compose.mainClock.advanceTimeBy(PAST_ONE_STORY_MS)
            awaitFrames { frame.get()?.identity?.timestamp == own[1].timestamp && frame.get()?.started == true }
            assertTrue("header position", exists(hasText("2 of 2", substring = true)))
            awaitFrames { channelsNear(stagePixel(), STORY_BLUE) }

            compose.mainClock.advanceTimeBy(PAST_ONE_STORY_MS)
            awaitFrames { exists(tabNode("Stories") and isSelected()) }
            assertTrue("the viewer is still open", !exists(hasTestTag(StoryViewerTags.ROOT)))
        }

        // The order a recipient gets: the same two stories authored by the peer, unviewed, through the same :core rule.
        val copy = own.map { it.copy(authorAci = peer.aci, viewed = false) }
        val now = System.currentTimeMillis()
        val recipient = StoryViewer(StoryFormat.sections(copy, now, { it }, { it }), copy, peer.aci, now)
        val recipientOrder = mutableListOf<Long>()
        while (true) {
            val selection = recipient.selection ?: break
            recipientOrder += selection.story.timestamp
            recipient.next()
        }
        assertEquals("recipient order", own.map { it.timestamp }, recipientOrder)
        assertEquals("played order", recipientOrder, started.map { it.identity.timestamp })
    }

    private fun stagePixel(): Int {
        val bitmap = compose.onNode(hasTestTag(StoryViewerTags.STAGE)).bitmap()
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
    }

    private val image = hasTestTag(StoriesTags.MY_STORY_IMAGE)

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun existsUnmerged(matcher: SemanticsMatcher) = compose.onAllNodes(
        matcher,
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    /** Bounded: advances the held clock one frame per check until [condition] holds. */
    private fun awaitFrames(condition: () -> Boolean) = compose.waitUntil(ASYNC_TIMEOUT_MS) {
        compose.mainClock.advanceTimeByFrame()
        condition()
    }

    private companion object {
        /** Just past the 5 s a story plays, bracketing the boundary as the held-clock playback tests do. */
        const val PAST_ONE_STORY_MS = 5_032L
    }
}
