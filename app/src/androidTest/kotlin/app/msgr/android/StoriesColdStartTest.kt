package app.msgr.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.nav.StoriesTabsProbe
import app.msgr.android.ui.nav.TopLevelTab
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-11.154-ANDROID AC2 over MainActivity and msgr.db: the Stories switch is stored through the production writer
 * (Settings.setStories), msgr.db is closed so the launch opens it cold, and [StoriesTabsProbe] records every tab list
 * the shell commits from its FIRST composition — a flash of the wrong bar is transient, so a settled-state check alone
 * cannot see it.
 *
 * - Off: no recorded list ever holds Stories; the bar settles at Chats, Calls, Settings with Chats selected (the
 *   Stories-off redirect never fired on the unread state). Pre-fix (rememberStoriesOn read on until msgr.db emitted)
 *   the first record was the four-tab list — red.
 * - On: no recorded list ever lacks Stories, and the four tabs settle. That the unread bar keeps the settled bar's
 *   measured height (no layout jump) is measured directly in StoriesTabBarUnknownTest.
 */
@RunWith(AndroidJUnit4::class)
class StoriesColdStartTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    /** Every tab list the shell committed, in order (null: the switch not read yet). */
    private val recorded = CopyOnWriteArrayList<List<TopLevelTab>?>()

    @After
    fun clearProbe() {
        StoriesTabsProbe.onTabs = null
    }

    @Test
    fun storedOffColdStartNeverDrawsTheStoriesTab() {
        storeStoriesThenCloseDb(on = false)
        StoriesTabsProbe.onTabs = { recorded += it }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(ASYNC_TIMEOUT_MS) { recorded.lastOrNull() == THREE_TABS }
            compose.awaitNode(tabItem("Chats") and isSelected())
            compose.waitForIdle()

            val withStories = recorded.filter { it != null && TopLevelTab.Stories in it }
            assertTrue("a tab list with Stories was drawn on an off cold start: $recorded", withStories.isEmpty())
            assertEquals("tabs settled with the switch off", ALL_LABELS - "Stories", drawnTabs())
        }
    }

    @Test
    fun storedOnColdStartDrawsFourTabsAndNeverTheThreeTabBar() {
        storeStoriesThenCloseDb(on = true)
        StoriesTabsProbe.onTabs = { recorded += it }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(ASYNC_TIMEOUT_MS) { recorded.lastOrNull() == TopLevelTab.entries.toList() }
            compose.awaitNode(tabItem("Stories"))
            compose.waitForIdle()

            val withoutStories = recorded.filter { it != null && TopLevelTab.Stories !in it }
            assertTrue("a tab list without Stories was drawn on an on cold start: $recorded", withoutStories.isEmpty())
            assertEquals("tabs settled with the switch on", ALL_LABELS, drawnTabs())
            assertTrue("Chats must be selected", has(tabItem("Chats") and isSelected()))
        }
    }

    /** Writes the Stories switch through Settings on msgr.db's writer, then closes msgr.db so the launch opens it. */
    private fun storeStoriesThenCloseDb(on: Boolean) {
        runBlocking {
            withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).privacy.setStories(on) }
        }
        closeMsgrDb()
    }

    /** The labels of the bottom bar's tab items, in order. */
    private fun drawnTabs(): List<String> = ALL_LABELS.filter { has(tabItem(it)) }

    private fun has(node: SemanticsMatcher): Boolean = compose.onAllNodes(node).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        val ALL_LABELS = listOf("Chats", "Calls", "Stories", "Settings")
        val THREE_TABS = TopLevelTab.entries - TopLevelTab.Stories

        /** A bottom-bar tab item: its label on a Role.Tab node. */
        fun tabItem(label: String): SemanticsMatcher = hasText(label) and isTab

        private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    }
}
