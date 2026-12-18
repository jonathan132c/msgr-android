package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-33.9-ANDROID AC5 (chat-list half), the stateless list: a row locked on this phone keeps its title and avatar and
 * reads "Locked: screenshots allowed" (tagged) where its preview was — the preview text has no node at all, merged or
 * not, and the row's description never includes it; a search by the preview text excludes the row while a search by its
 * title finds it; an unlocked control row keeps its preview; and the preview returns when the lock is lifted.
 */
@RunWith(AndroidJUnit4::class)
class ChatListScreenshotLockTest {
    @get:Rule
    val compose = createComposeRule()

    private var locked by mutableStateOf(setOf(MARA))
    private var query by mutableStateOf("")

    private val rows =
        listOf(
            ConversationRow(id = MARA, title = "Mara", previewKind = "text", previewText = SECRET, lastMessageAt = NOW),
            ConversationRow(
                id = DAD,
                title = "Dad",
                previewKind = "text",
                previewText = "lunch on sunday?",
                lastMessageAt = NOW - 1,
            ),
        )

    private fun show() {
        compose.setContent {
            val ui = ChatListUi(rows, emptyList(), ChatFilter.All, query = query, locked = locked)
            MsgrTheme {
                ChatListScreen(ui = ui, actions = NoActions, formatter = ChatTimeFormatter(clock = { NOW }))
            }
        }
    }

    private fun nodesWithText(text: String): Int {
        val nodes = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true)
        return nodes.fetchSemanticsNodes().size
    }

    @Test
    fun aLockedRowShowsTheLockTextInsteadOfItsPreviewAndKeepsItsTitle() {
        show()

        compose.onNodeWithTag(ChatListTags.row(MARA)).assertIsDisplayed()
        // The row merges its children, so the preview line's own tag is only in the unmerged tree.
        val lockedPreview = compose.onNodeWithTag(ChatListTags.LOCKED_PREVIEW, useUnmergedTree = true)
        lockedPreview.assertIsDisplayed()
        val shown = lockedPreview.fetchSemanticsNode().config[SemanticsProperties.Text]
        assertEquals("the locked preview text", listOf("Locked: screenshots allowed"), shown.map { it.text })
        assertEquals("nodes holding the preview text", 0, nodesWithText(SECRET))
        assertTrue("the title stays on the locked row", nodesWithText("Mara") > 0)
        val config = compose.onNodeWithTag(ChatListTags.row(MARA)).fetchSemanticsNode().config
        val description = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertFalse("the row's description includes the preview: $description", description.any { SECRET in it })
    }

    @Test
    fun theUnlockedControlRowKeepsItsPreview() {
        show()

        assertTrue("Dad's preview", nodesWithText("lunch on sunday?") > 0)
        assertEquals("locked previews on screen", 1, compose.onAllNodesWithTag(ChatListTags.LOCKED_PREVIEW))
    }

    @Test
    fun searchingByThePreviewTextExcludesTheLockedRowAndSearchingByTitleFindsIt() {
        show()

        compose.runOnIdle { query = "nine" }
        compose.waitForIdle()
        assertEquals("rows after searching the preview text", 0, compose.onAllNodesWithTag(ChatListTags.row(MARA)))

        compose.runOnIdle { query = "Mara" }
        compose.waitForIdle()
        assertEquals("rows after searching the title", 1, compose.onAllNodesWithTag(ChatListTags.row(MARA)))
    }

    @Test
    fun thePreviewReturnsOnceTheLockIsLifted() {
        show()

        compose.runOnIdle { locked = emptySet() }
        compose.waitForIdle()

        assertTrue("the preview text is back", nodesWithText(SECRET) > 0)
        assertEquals("locked previews after unlock", 0, compose.onAllNodesWithTag(ChatListTags.LOCKED_PREVIEW))
    }

    private fun ComposeContentTestRule.onAllNodesWithTag(tag: String): Int {
        val nodes = onAllNodes(hasTestTag(tag), useUnmergedTree = true)
        return nodes.fetchSemanticsNodes().size
    }

    private object NoActions : ChatListActions {
        override val row: ChatRowActions =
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

        override fun onQueryChange(query: String) = Unit

        override fun onFilterSelect(filter: ChatFilter) = Unit

        override fun onOpenRequests() = Unit

        override fun onCamera() = Unit

        override fun onMoreOptions() = Unit

        override fun onEditFolders() = Unit
    }

    private companion object {
        const val MARA = "mara-chat"
        const val DAD = "dad-chat"
        const val SECRET = "meet at nine"
        const val NOW = 1_700_000_000_000L
    }
}
