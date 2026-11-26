package app.msgr.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.core.stories.StoryFormat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoryViewedPersistenceTest {
    private val compose = createEmptyComposeRule()
    private val relay = TlsRegistrationServer(emptyMap())
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule())
        .around(relay).around(FreshSettingsRule()).around(scale).around(compose)

    @Test
    fun productionViewedWritesSurviveReopenWithoutChatOutboxRowsOrSubmittedEnvelopes() {
        scale.set("0")
        val now = System.currentTimeMillis()
        seedViewer(viewerStories(now))
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(tabNode("Stories"))
            compose.onNode(tabNode("Stories")).performClick()
            compose.awaitNode(hasTestTag(StoriesTags.row(VIEWER_MARA)))
            val baseline = relay.recorded.size
            // The open viewer's StoryViewerClock awaits every frame (wall-clock expiry runs even while paused), so
            // an auto-advancing test clock never idles; hold it and advance frames toward each named signal.
            compose.mainClock.autoAdvance = false
            compose.onNode(hasTestTag(StoriesTags.row(VIEWER_MARA))).performClick()
            awaitFramesUntilNode(hasText("2 h ago · 2 of 3"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedViewerStories().count { it.viewed } == 2 }
            val next = compose.onNode(hasContentDescription(TOMATOES)).fetchSemanticsNode()
                .config[SemanticsActions.CustomActions].single { it.label == "Next story" }
            var handled = false
            compose.runOnUiThread { handled = next.action() }
            assertTrue("next story action refused", handled)
            awaitFramesUntilNode(hasText("2 h ago · 3 of 3"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedViewerStories().all { it.viewed } }
            compose.onNode(hasContentDescription("Close")).performClick()
            awaitFramesUntilNode(hasTestTag(StoriesTags.SECTION_VIEWED))
            compose.mainClock.autoAdvance = true
            val submits = relay.recorded.drop(baseline).filter { it.method == "PUT" && it.path.orEmpty().contains("/messages") }
            assertTrue("viewing submitted envelopes: $submits", submits.isEmpty())
        }
        closeMsgrDb()
        val persisted = storedViewerStories()
        assertEquals("story count after reopen", 3, persisted.size)
        assertTrue("viewed flags after reopen", persisted.all { it.viewed })
        assertTrue("row remained in New", StoryFormat.sections(persisted, now, { "Mara" }, { "Group" }).fresh.isEmpty())
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                val messages = MsgrDb.get(targetContext()).messages
                assertTrue("viewing created chat rows", messages.messages(VIEWER_CHAT).isEmpty())
                assertEquals("viewing queued outbox", null, messages.nextOutboxAttemptAt())
            }
        }
    }

    private fun awaitFramesUntilNode(matcher: SemanticsMatcher) = compose.waitUntil(ASYNC_TIMEOUT_MS) {
        compose.mainClock.advanceTimeByFrame()
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }
}
