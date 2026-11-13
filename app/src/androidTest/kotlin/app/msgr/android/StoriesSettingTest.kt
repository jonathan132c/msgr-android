package app.msgr.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.core.content.Content
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-23.2-ANDROID AC5 over MainActivity, msgr.db and a TLS relay serving a peer's real libsignal ciphertext tagged
 * `story`: a story from an accepted contact is stored while the switch is on; turning Privacy's Stories switch off
 * leaves exactly Chats, Calls and Settings in the bottom bar, empties the stories table through the EXPLICIT path (the
 * stored story was hours from its 24 h), and a story envelope served while off is acknowledged (the relay sees its
 * DELETE) and not stored; turned back on, the Stories tab returns, empty. Each step waits on its own signal.
 */
@RunWith(AndroidJUnit4::class)
class StoriesSettingTest {
    private val mailbox = MailboxServer()
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())
            .around(compose)

    private val mara = Peer()

    @Test
    fun offLeavesThreeTabsEmptiesStoriesAndDropsAnIncomingStoryAndOnBringsTheTabBack() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(tabItem("Stories"))
            assertEquals("tabs with the switch on", ALL_TABS, visibleTabs())
            val runtime = checkNotNull(runBlocking { Messaging.get(targetContext()) }) { "no messaging runtime" }

            val stored = deliverStory(System.currentTimeMillis() - HOUR_MS)
            assertTrue("the first story was not acknowledged", mailbox.awaitReceived { "DELETE" in it && stored in it })
            assertEquals("stories stored while on", 1, storedCount())

            compose.openPrivacy()
            compose.tapPrivacyRow(PrivacyTags.STORIES)
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedRow() == "false" }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedCount() == 0 }
            compose.awaitNoNode(tabItem("Stories"))
            assertEquals("tabs with the switch off", ALL_TABS - "Stories", visibleTabs())

            // The gate reads the runtime's live follower; wait on that, then serve a story while off.
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !runtime.storiesOn() }
            val dropped = deliverStory(System.currentTimeMillis())
            assertTrue("the off story was not acknowledged", mailbox.awaitReceived { "DELETE" in it && dropped in it })
            assertEquals("stories after an envelope served while off", 0, storedCount())

            compose.tapPrivacyRow(PrivacyTags.STORIES)
            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedRow() == "true" }
            compose.awaitNode(tabItem("Stories"))
            assertEquals("tabs back on", ALL_TABS, visibleTabs())
            compose.onNode(tabItem("Stories")).performClick()
            compose.awaitNode(hasTestTag(StoriesTags.EMPTY) and hasText("No stories yet"))
        }
    }

    /** Serves one story from Mara tagged `story` and drains; returns its guid once the drain has returned. */
    private fun deliverStory(timestamp: Long): String {
        val story = Content.Story(timestamp, text = StoryText("Rally at noon", "#3E6B14", StoryFont.Display))
        val (guid, json) = mara.envelopeOf(story)
        mailbox.enqueue(guid, json.replace(""""type":"${EnvelopeType.PREKEY}"""", """"type":"${EnvelopeType.STORY}""""))
        assertNotNull("the drain did not run", runBlocking { LiveDelivery.drain(targetContext(), null) })
        return guid
    }

    /** The labels of the bottom bar's tab items, in order. */
    private fun visibleTabs(): List<String> = ALL_TABS.filter {
        compose.onAllNodes(tabItem(it)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun storedCount(): Int = runBlocking {
        withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).stories.all().size }
    }

    private fun storedRow(): String? = runBlocking { msgrDb().settings.values.first()[SettingKeys.STORIES] }

    private companion object {
        const val MARA = "c-mara"
        val ALL_TABS = listOf("Chats", "Calls", "Stories", "Settings")

        /** A bottom-bar tab item: its label on a Role.Tab node (the Privacy row "Stories" is a switch, not a tab). */
        fun tabItem(label: String): SemanticsMatcher = hasText(label) and isTab

        private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    }
}
