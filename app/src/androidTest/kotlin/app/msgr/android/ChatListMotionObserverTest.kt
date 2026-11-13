package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.conversation.LocalMotionObserverProbe
import app.msgr.android.ui.conversation.MotionObserverProbe
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.TypingLabel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.150-ANDROID: the chat list registers ONE animator-scale ContentObserver for the whole list, not one per
 * composed row (typing or not), and scrolling rows in and out of the LazyColumn registers no more. Counted through the
 * test-only LocalMotionObserverProbe that rememberMotionEnabled reports to (ContentResolver.registerContentObserver
 * is final). Against the pre-fix per-row read the counts equal the composed rows.
 *
 * The measured scale-0 behavior (static 90 % dots, no swap animation) stays ChatListTypingDotsTest's.
 */
@RunWith(AndroidJUnit4::class)
class ChatListMotionObserverTest {
    @get:Rule
    val compose = createComposeRule()

    /** Registrations ever made, and those still live (registered minus unregistered). */
    private val registered = AtomicInteger()
    private val live = AtomicInteger()
    private val probe =
        object : MotionObserverProbe {
            override fun registered() {
                registered.incrementAndGet()
                live.incrementAndGet()
            }

            override fun unregistered() {
                live.decrementAndGet()
            }
        }

    private val noRowActions =
        object : ChatRowActions {
            override fun open(row: ConversationRow) = Unit

            override fun setPinned(
                row: ConversationRow,
                pinned: Boolean,
            ) = Unit

            override fun setMuted(
                row: ConversationRow,
                muted: Boolean,
            ) = Unit

            override fun markRead(row: ConversationRow) = Unit

            override fun moveToFolder(
                row: ConversationRow,
                folder: String?,
            ) = Unit

            override fun delete(row: ConversationRow) = Unit
        }

    private val noActions =
        object : ChatListActions {
            override val row: ChatRowActions = noRowActions

            override fun onQueryChange(query: String) = Unit

            override fun onFilterSelect(filter: ChatFilter) = Unit

            override fun onOpenRequests() = Unit

            override fun onCamera() = Unit

            override fun onMoreOptions() = Unit

            override fun onEditFolders() = Unit
        }

    private fun rows(count: Int) = (1..count).map {
        ConversationRow(id = "row$it", title = "Contact $it", previewKind = "text", previewText = "hi $it")
    }

    private fun show(
        rows: List<ConversationRow>,
        typing: Map<String, TypingLabel> = emptyMap(),
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalMotionObserverProbe provides probe) {
                MsgrTheme {
                    ChatListScreen(
                        ui = ChatListUi(rows, emptyList(), ChatFilter.All, "", typing = typing),
                        actions = noActions,
                        formatter = ChatTimeFormatter(clock = { T0 }),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun threeNonTypingRowsAndOneTypingRowShareOneObserver() {
        show(rows(4), typing = mapOf("row2" to TypingLabel.Direct))
        compose.onNodeWithTag(ChatListTags.row("row4")).assertExists()
        compose.onNodeWithTag(ChatListTags.TYPING, useUnmergedTree = true).assertExists()

        assertEquals("observers registered for a 4-row list", 1, registered.get())
        assertEquals("observers live for a 4-row list", 1, live.get())
    }

    @Test
    fun scrollingRowsInAndOutRegistersNoFurtherObserver() {
        val all = rows(40)
        show(all)

        compose.onNode(hasTestTag(ChatListTags.LIST)).performScrollToIndex(all.lastIndex)
        compose.onNode(hasTestTag(ChatListTags.LIST)).performScrollToIndex(0)
        compose.waitForIdle()
        compose.onNodeWithTag(ChatListTags.row("row1")).assertExists()

        assertEquals("observers registered across a full scroll down and back", 1, registered.get())
        assertEquals("observers live after the scroll", 1, live.get())
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
    }
}
