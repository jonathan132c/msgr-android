package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.rules.ExternalResource

/** Starts and ends each test with default settings, so a chip chosen by one test never filters the next. */
class FreshSettingsRule : ExternalResource() {
    override fun before() = MsgrSettingsStore.get(targetContext()).clearForTest()

    override fun after() = MsgrSettingsStore.get(targetContext()).clearForTest()
}

/** The app's own ConversationDao (the same instance the screen collects), opened on the single-writer dispatcher. */
fun conversationDao(): ConversationDao = runBlocking {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).conversations }
}

/** Writes [rows] through the DAO — never raw SQL — so its change counter fires exactly as production writes do. */
fun seedConversations(vararg rows: ConversationRow) = runBlocking {
    val dao = conversationDao()
    rows.forEach { dao.upsert(it) }
}

/** The rows msgr.db holds right now, read through the DAO's Flow. */
fun storedConversations(): List<ConversationRow> = runBlocking { conversationDao().conversations.first() }

/** Matcher for the chat-list row of conversation [id]. */
fun chatRow(id: String): SemanticsMatcher = hasTestTag(ChatListTags.row(id))

/** Waits (bounded) until no node matches [matcher]; the list re-renders off the DAO's Flow, not the compose clock. */
fun ComposeTestRule.awaitNoNode(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) { onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
}

/** Milliseconds in an hour, for seeding relative timestamps. */
const val HOUR_MS = 3_600_000L
