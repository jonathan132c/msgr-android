package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListRoute
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * MSGR-34.5-ANDROID AC3: the production chat list (ChatListRoute over msgr.db) draws a row sent seven or more days ago
 * in the current year as a short month date, "Dec 3", never dd/MM, and a prior-year row with its year. The route's
 * documented test clock is pinned to Thursday 2026-12-10 15:00 in the device zone, and the rows are seeded in that same
 * zone, so the emulator's zone cannot move a label. Waits are on nodes only.
 */
@RunWith(AndroidJUnit4::class)
class ChatListTimeColumnTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val zone = ZoneId.systemDefault()
    private val pinnedNow = LocalDateTime.parse("2026-12-10T15:00").atZone(zone).toInstant().toEpochMilli()

    private fun at(text: String): Long = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    /** Seeds one row last active at [sent], shows the production route on the pinned clock, and reads its time text. */
    private fun timeTextOf(sent: Long): String {
        seedConversations(
            ConversationRow(
                id = "ada",
                title = "Ada Lin",
                previewKind = "text",
                previewText = "See you then",
                lastMessageAt = sent,
            ),
        )
        compose.setContent {
            MsgrTheme {
                ChatListRoute(onOpenConversation = {}, onOpenRequests = {}, clock = { pinnedNow })
            }
        }
        compose.awaitNode(chatRow("ada"))
        val time = hasTestTag(ChatListTags.time("ada"))
        // The row merges its children, so the time column is only a node of the unmerged tree.
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.onAllNodes(time, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        val node = compose.onNode(time, useUnmergedTree = true)
        node.assertIsDisplayed()
        return node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
    }

    @Test
    fun aChatSentSevenOrMoreDaysAgoThisYearShowsItsShortMonthDate() {
        val sent = at("2026-12-03T14:02")

        val text = timeTextOf(sent)

        val fromFormat = ChatTimeFormatter(clock = { pinnedNow }).format(sent)
        assertEquals("the column takes its text from ChatTimeFormatter; read \"$text\"", fromFormat, text)
        assertEquals("a chat from 2026-12-03 reads as the short-month form; read \"$text\"", "Dec 3", text)
        assertFalse("the column must not read dd/MM; read \"$text\"", Regex("\\d{2}/\\d{2}").containsMatchIn(text))
    }

    @Test
    fun aChatFromAPriorYearShowsTheYear() {
        val text = timeTextOf(at("2025-12-06T14:02"))

        assertEquals("a chat from 2025-12-06 reads with its year; read \"$text\"", "Dec 6, 2025", text)
    }
}
