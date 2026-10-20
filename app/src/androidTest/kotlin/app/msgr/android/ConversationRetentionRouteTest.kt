package app.msgr.android

import android.app.Activity
import android.view.WindowManager
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.13-ANDROID over the real route: 120 retained rows (expiry disabled) in msgr.db, written through the DAOs,
 * opened from the chat list in [MainActivity]. 120 is past one MESSAGE_PAGE (100), so the seeded first message is only
 * reachable through the route's own window policy — the oldest loaded row scrolling into view widens the window.
 * Every check reads real screen rows by their message ids and msgr.db through its own MessageDao; stored ids,
 * presented ids and visible spans are kept apart (ConversationRetentionSupport). FLAG_SECURE holds throughout.
 */
@RunWith(AndroidJUnit4::class)
class ConversationRetentionRouteTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var secure = false
        onActivity { secure = (it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0 }
        return secure
    }

    private fun ActivityScenario<MainActivity>.activity(): Activity {
        var activity: Activity? = null
        onActivity { activity = it }
        return checkNotNull(activity) { "no activity" }
    }

    /** Runs [block] on the app's own MessageDao, on the single-writer dispatcher, as production writes do. */
    private fun <T> store(block: (MessageDao) -> T): T = runBlocking {
        withContext(MsgrDb.dispatcher) { block(MsgrDb.get(targetContext()).messages) }
    }

    /** The STORED ledger: every message id msgr.db holds for the conversation, oldest first. */
    private fun storedIds(): List<String> = store { dao -> dao.messages("mara").map { it.id } }

    /** How many presented nodes still show an outgoing row's pre-receipt meta line. */
    private fun sentRows(): Int = compose.onAllNodes(hasText(SENT_META, substring = true)).fetchSemanticsNodes().size

    private fun openConversation(newest: String) {
        compose.awaitNode(chatRow("mara"))
        compose.onNode(chatRow("mara")).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.message(newest)))
        compose.waitForIdle()
    }

    /**
     * Scrolls back to [oldest] through the production window: the oldest LOADED row coming into view asks the route
     * for the next page, and the scroll retries (bounded) until that page has arrived and [oldest] is on screen.
     */
    private fun reachSeededFirst(
        oldest: String,
        label: String,
    ) {
        compose.scrollListToNode(ConversationTags.LIST, hasTestTag(ConversationTags.message(oldest)))
        compose.revealByKey(oldest, label)
    }

    /**
     * AC1 and AC2 over msgr.db: repeated fast scrolling with reversals and both boundaries settles on a non-blank
     * viewport; the seeded first message (beyond the first window) and the seeded last are reachable; a sweep finds
     * every stored id presented once and on screen; msgr.db still holds every seeded row.
     */
    @Test
    fun everySeededMessageStaysStoredAndReachableThroughFastBoundaryScrolling() {
        val seeded = seedRetentionConversation()
        val ids = seeded.map { it.id }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation(ids.last())
            compose.assertViewportNotBlank("opened")

            compose.stressScroll(STRESS_ROUNDS, ids[ids.size - MESSAGE_PAGE_ROWS], ids.last(), "fast scrolling, first window")
            reachSeededFirst(ids.first(), "seeded first message, beyond the first window")
            compose.assertViewportNotBlank("at the seeded first message")
            compose.stressScroll(STRESS_ROUNDS, ids.first(), ids.last(), "fast scrolling, whole history loaded")
            compose.revealByKey(ids.last(), "seeded last message")

            compose.sweep(ids, "msgr.db conversation")
            assertEquals("stored ids after scrolling", ids, storedIds())
            assertEquals("conversation: FLAG_SECURE", true, scenario.secure())
        }
    }

    /**
     * AC2 over msgr.db: receipts written through the DAO mid-fling re-emit the production Flow; no stored row is lost
     * from the screen or doubled. Navigating back to the chat list and into the conversation again — the same activity,
     * no restart — renders it at the newest message, with the seeded first message still reachable and msgr.db whole.
     */
    @Test
    fun receiptsMidScrollAndLeavingAndReturningKeepTheConversationWhole() {
        val seeded = seedRetentionConversation()
        val ids = seeded.map { it.id }
        val outgoing = seeded.filter { it.senderAci == SERVED_ACI && it.status != null }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val activity = scenario.activity()
            openConversation(ids.last())

            val firstWindowOldest = ids[ids.size - MESSAGE_PAGE_ROWS]
            compose.stressScroll(STRESS_ROUNDS, firstWindowOldest, ids.last(), "receipts mid-fling") { step ->
                val target = if (step % 2 == 0) MessageStatus.Delivered else MessageStatus.Read
                val batch = outgoing.filterIndexed { i, _ -> i % RECEIPT_BATCHES == step % RECEIPT_BATCHES }
                store { dao -> dao.advanceStatus("mara", SERVED_ACI, batch.map(MessageRow::sentAt), target) }
            }
            // The signal that the writes reached the screen: no presented outgoing row still reads "Sent".
            store { dao -> dao.advanceStatus("mara", SERVED_ACI, outgoing.map(MessageRow::sentAt), MessageStatus.Read) }
            runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { sentRows() == 0 } }
            assertEquals("presented rows still reading Sent after every receipt", 0, sentRows())
            reachSeededFirst(ids.first(), "seeded first message after receipts")
            compose.sweep(ids, "after receipts")
            assertEquals("stored ids after receipts", ids, storedIds())

            compose.onNode(hasContentDescription("Back to chats")).performClick()
            compose.awaitNode(chatRow("mara"))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !scenario.secure() }
            compose.onNode(hasTestTag(ConversationTags.ROOT)).assertDoesNotExist()

            openConversation(ids.last())
            assertSame("the app restarted (a new activity) on the way back", activity, scenario.activity())
            assertEquals("newest ${ids.last()} fully visible on return", true, compose.messageFullyInList(ids.last()))
            compose.assertViewportNotBlank("returned")
            compose.assertNoDuplicateRows("returned")
            reachSeededFirst(ids.first(), "seeded first message after returning")
            assertEquals("stored ids after returning", ids, storedIds())
            assertTrue("conversation after returning: FLAG_SECURE", scenario.secure())
        }
    }

    private companion object {
        const val STRESS_ROUNDS = 3
        const val RECEIPT_BATCHES = 3

        /** The route's first window: MESSAGE_PAGE rows (ConversationRoute), so its oldest loaded row is this far back. */
        const val MESSAGE_PAGE_ROWS = 100

        /** An outgoing bubble's meta line before any receipt: "HH:mm · Sent". */
        const val SENT_META = " · Sent"
    }
}
