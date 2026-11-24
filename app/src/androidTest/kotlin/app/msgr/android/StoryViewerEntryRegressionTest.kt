package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.nav.ShellTags
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryViewerTags
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/** Uses only existing entry APIs and literal UI expectations: before the viewer, the row has no click action. */
@RunWith(AndroidJUnit4::class)
class StoryViewerEntryRegressionTest {
    private val compose = createEmptyComposeRule()
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule())
        .around(FreshSettingsRule()).around(scale).around(compose)

    @Test
    fun realStoriesRowStartsAtSecondUnderSecureWindowAndCloseReturnsToStories() {
        scale.set("0") // Entry proof does not depend on a duration elapsing during navigation.
        seedViewer(viewerStories(System.currentTimeMillis()))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(tabNode("Stories"))
            compose.onNode(tabNode("Stories")).performClick()
            compose.awaitNode(hasTestTag(StoriesTags.row(VIEWER_MARA)))
            compose.onNode(hasTestTag(StoriesTags.row(VIEWER_MARA))).performClick()
            compose.awaitNode(hasText("2 h ago · 2 of 3"))
            compose.onNode(hasContentDescription(TOMATOES)).assertExists()
            compose.onNode(hasTestTag(ShellTags.TAB_BAR)).assertDoesNotExist()
            val secure = AtomicBoolean()
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                scenario.onActivity { secure.set(it.isWindowSecure()) }
                secure.get()
            }
            assertTrue("viewer must acquire FLAG_SECURE with block_screenshots off", secure.get())
            compose.onNode(hasContentDescription("Close")).performClick()
            compose.awaitNoNode(hasTestTag(StoryViewerTags.ROOT))
            compose.awaitNode(tabNode("Stories") and isSelected())
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                scenario.onActivity { secure.set(it.isWindowSecure()) }
                !secure.get()
            }
        }
    }

    @Test
    fun realStoriesRowWithEveryStoryViewedStartsAtFirst() {
        scale.set("0")
        seedViewer(viewerStories(System.currentTimeMillis()).map { it.copy(viewed = true) })
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(tabNode("Stories"))
            compose.onNode(tabNode("Stories")).performClick()
            compose.awaitNode(hasTestTag(StoriesTags.row(VIEWER_MARA)))
            compose.onNode(hasTestTag(StoriesTags.row(VIEWER_MARA))).performClick()
            compose.awaitNode(hasText("2 h ago · 1 of 3"))
        }
    }

    @Test
    fun moreOptionsOpensTheRealDirectConversationWhoseIdIsDifferentFromTheOwnerAci() {
        scale.set("0")
        seedViewer(viewerStories(System.currentTimeMillis()))
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(tabNode("Stories"))
            compose.onNode(tabNode("Stories")).performClick()
            compose.awaitNode(hasTestTag(StoriesTags.row(VIEWER_MARA)))
            compose.onNode(hasTestTag(StoriesTags.row(VIEWER_MARA))).performClick()
            compose.awaitNode(hasText("2 h ago · 2 of 3"))
            compose.onNode(hasContentDescription("More options")).performClick()
            compose.awaitNode(hasText("Go to chat"))
            compose.onNode(hasText("Go to chat")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.ROOT))
            compose.awaitNode(hasText("Mara Okafor"))
            compose.awaitNoNode(hasTestTag(StoryViewerTags.ROOT))
        }
    }

    @Test
    fun naturalCompletionTraversesTheNextRowAndReturnsToTheSelectedStoriesTab() {
        scale.set("1")
        val now = System.currentTimeMillis()
        val stories = viewerStories(now)
        val group = stories.first().copy(
            authorAci = "another-author",
            timestamp = now - 4 * HOUR_MS,
            groupId = VIEWER_GROUP,
            viewed = false,
        )
        seedViewer(stories + group)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(tabNode("Stories"))
            compose.onNode(tabNode("Stories")).performClick()
            compose.awaitNode(hasTestTag(StoriesTags.row(VIEWER_MARA)))
            // Hold the clock before the viewer's per-frame playback starts: an auto-advancing clock never idles
            // under animator scale 1 and would play every story in virtual time before any assertion ran.
            compose.mainClock.autoAdvance = false
            compose.onNode(hasTestTag(StoriesTags.row(VIEWER_MARA))).performClick()
            awaitFrames { exists(hasText("2 h ago · 2 of 3")) }
            // The entry is RESUMED, so playback runs, once the transition has removed the Stories row.
            awaitFrames { !exists(hasTestTag(StoriesTags.row(VIEWER_MARA))) }
            compose.mainClock.advanceTimeBy(10_032)
            awaitFrames { exists(hasText("4 h ago · 1 of 1")) }
            compose.onNode(hasText("Tenants Union")).assertExists()
            compose.mainClock.advanceTimeBy(5000)
            awaitFrames { exists(tabNode("Stories") and isSelected()) }
            compose.onNode(hasTestTag(StoryViewerTags.ROOT)).assertDoesNotExist()
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** Bounded: advances the held clock one frame per check until [condition] holds. */
    private fun awaitFrames(condition: () -> Boolean) = compose.waitUntil(ASYNC_TIMEOUT_MS) {
        compose.mainClock.advanceTimeByFrame()
        condition()
    }
}
