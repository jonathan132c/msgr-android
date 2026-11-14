package app.msgr.android

import android.app.Activity
import android.view.WindowManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryViewerTags
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-23.11-ANDROID AC10, AC2 and AC9 over PRODUCTION navigation: MainActivity, the shell's NavHost and msgr.db. A
 * Stories-tab row opens stories/view/{rowId} at its first unviewed story (else its first) under FLAG_SECURE, which the
 * Stories tab itself does not set; the walk goes on to the next row in the tab's order and, after the last, back to
 * the Stories tab; "Go to chat" lands on the author's conversation and Close returns to the tab. The compose clock is
 * held from the row tap on (the viewer runs a frame loop), so story time is exactly the frames stepped.
 */
@RunWith(AndroidJUnit4::class)
class StoryViewerFlowTest {
    private val compose = createEmptyComposeRule()
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(scale)
            .around(compose)

    private val now = System.currentTimeMillis()

    @Before
    fun pinExpiryClock() {
        StoryExpiryRunner.clock = { now }
    }

    @After
    fun restoreExpiryClock() {
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    @Test
    fun aRowOpensAtItsFirstUnviewedStoryUnderFlagSecureThenWalksToTheNextRowAndBackToTheTab() {
        seedViewerConversations()
        seedMaraStories(now, withGroup = true)
        launchOnStories { scenario ->
            openRow(VIEWER_MARA)
            compose.awaitHeld(viewerSubtitle("2 h ago · 2 of 3"))
            assertTrue("viewer: FLAG_SECURE not set", scenario.secure())
            compose.onNode(tabItem("Stories")).assertDoesNotExist()

            compose.mainClock.advanceTimeBy(STORY_PLUS_FRAMES)
            compose.awaitHeld(viewerSubtitle("0 min ago · 3 of 3"))
            compose.mainClock.advanceTimeBy(STORY_PLUS_FRAMES)
            compose.awaitHeld(hasTestTag(StoryViewerTags.NAME) and hasText("Tenants Union"))
            compose.awaitHeld(viewerSubtitle("1 h ago · 1 of 1"))

            compose.mainClock.advanceTimeBy(STORY_PLUS_FRAMES)
            compose.awaitHeld(hasTestTag(StoriesTags.ROOT))
            compose.awaitHeldGone(hasTestTag(StoryViewerTags.ROOT))
        }
    }

    @Test
    fun aRowWhoseStoriesAreAllViewedOpensAtItsFirst() {
        seedViewerConversations()
        seedMaraStories(now, allViewed = true)
        launchOnStories {
            openRow(VIEWER_MARA)
            compose.awaitHeld(viewerSubtitle("4 h ago · 1 of 3"))
        }
    }

    @Test
    fun goToChatOpensMarasConversationAndCloseReturnsToTheStoriesTab() {
        seedViewerConversations()
        seedMaraStories(now)
        launchOnStories {
            openRow(VIEWER_MARA)
            compose.awaitHeld(viewerSubtitle("2 h ago · 2 of 3"))
            compose.onNode(hasTestTag(StoryViewerTags.MORE)).performClick()
            compose.awaitHeld(hasTestTag(StoryViewerTags.GO_TO_CHAT))
            compose.onNode(hasTestTag(StoryViewerTags.GO_TO_CHAT)).performClick()
            compose.awaitHeld(hasText("Mara Okafor") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            compose.awaitHeldGone(hasTestTag(StoryViewerTags.ROOT))
        }
        // The stories stay stored across launches: viewing only marked them.
        launchOnStories {
            openRow(VIEWER_MARA)
            compose.awaitHeld(hasTestTag(StoryViewerTags.CLOSE))
            compose.onNode(hasTestTag(StoryViewerTags.CLOSE)).performClick()
            compose.awaitHeld(hasTestTag(StoriesTags.ROOT))
            compose.awaitHeldGone(hasTestTag(StoryViewerTags.ROOT))
        }
    }

    /**
     * The review's thread PRRT_kwDOU_Np6c63eCvG: a link chip's "Open <host>?" dialog pauses the story on its OWN flag.
     * Its tap opens the dialog and NOT the More options menu (one shared flag opened both, and dismissing the menu
     * restarted the story under the dialog); the story holds while it shows and plays on once Cancel closes it.
     */
    @Test
    fun theLinkChipOpensOnlyItsDialogWhichHoldsTheStoryUntilCancelled() {
        seedViewerConversations()
        seedMaraStories(now, secondLink = "https://garden.example.org/plots")
        launchOnStories {
            openRow(VIEWER_MARA)
            compose.awaitHeld(viewerSubtitle("2 h ago · 2 of 3"))
            compose.onNode(hasTestTag(StoryViewerTags.LINK)).performClick()
            compose.awaitHeld(hasText("Open garden.example.org?"))
            compose.onAllNodes(hasTestTag(StoryViewerTags.GO_TO_CHAT)).assertCountEquals(0)

            compose.mainClock.advanceTimeBy(STORY_PLUS_FRAMES)
            compose.onNode(viewerSubtitle("2 h ago · 2 of 3")).assertExists()

            compose.onNode(hasText("Cancel")).performClick()
            compose.awaitHeldGone(hasText("Open garden.example.org?"))
            compose.mainClock.advanceTimeBy(STORY_PLUS_FRAMES)
            compose.awaitHeld(viewerSubtitle("0 min ago · 3 of 3"))
        }
    }

    /** Launches MainActivity on the Stories tab (live clock), with the animator scale at 1. */
    private fun launchOnStories(block: (ActivityScenario<MainActivity>) -> Unit) {
        scale.set("1")
        compose.mainClock.autoAdvance = true
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(tabItem("Stories"))
            compose.onNode(tabItem("Stories")).performClick()
            compose.awaitNode(hasTestTag(StoriesTags.row(VIEWER_MARA)))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !scenario.secure() }
            block(scenario)
            compose.mainClock.autoAdvance = true
        }
    }

    /** Holds the compose clock, then taps the row through the tab's own click action. */
    private fun openRow(key: String) {
        compose.mainClock.autoAdvance = false
        compose.onNode(hasTestTag(StoriesTags.row(key))).performClick()
    }

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var secure = false
        onActivity { secure = it.secureFlagSet() }
        return secure
    }

    private fun Activity.secureFlagSet(): Boolean = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0

    private companion object {
        /** One story's 5 s plus two frames (the frame that starts its timer counts from itself). */
        const val STORY_PLUS_FRAMES = 5_000L + 32L

        fun tabItem(label: String): SemanticsMatcher = hasText(label) and
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    }
}
