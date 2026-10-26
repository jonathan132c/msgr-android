package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The chat list's bottom padding under the folder undo bar (MSGR-11.53-ANDROID, nit 3 of MSGR-3.15-ANDROID), over the
 * stateless [ChatListScreen]. The bar is at least 52dp and takes up to two lines. At the default font scale its two
 * lines still fit in 52dp; at a large font scale they do not, and the list must reserve the bar's measured height.
 * The large scale is a [LocalDensity] override (no system setting is changed), and the premise that the bar really
 * grew is asserted before the layout check, so the check can never pass on a bar that stayed at 52dp.
 */
@RunWith(AndroidJUnit4::class)
class ChatListUndoBarPaddingTest {
    @get:Rule
    val compose = createComposeRule()

    private val ids = (1..LIST_ROWS).map { "row-$it" }

    private fun show(fontScale: Float) {
        val rows =
            ids.mapIndexed { i, id ->
                ConversationRow(id = id, title = "Chat ${i + 1}", lastMessageAt = NOW - i * HOUR_MS)
            }
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MsgrTheme {
                    ChatListScreen(
                        ui =
                        ChatListUi(
                            rows = rows,
                            folders = emptyList(),
                            filter = ChatFilter.All,
                            query = "",
                            undoName = LONG_NAME,
                        ),
                        actions = NoActions,
                        formatter = ChatTimeFormatter(clock = { NOW }),
                    )
                }
            }
        }
    }

    /** Scrolls the list to its very end (bottom padding included) and returns the last row's and the bar's bounds. */
    private fun lastRowAndBar(): Pair<DpRect, DpRect> {
        compose.scrollListToNode(ChatListTags.LIST, chatRow(ids.last()))
        repeat(END_SWIPES) { compose.onNodeWithTag(ChatListTags.LIST).performTouchInput { swipeUp() } }
        compose.waitForIdle()
        val last = compose.onNode(chatRow(ids.last())).getBoundsInRoot()
        val bar = compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).getBoundsInRoot()
        return last to bar
    }

    @Test
    fun aTwoLineUndoBarAtALargeFontStillLetsTheLastRowClearIt() {
        show(fontScale = LARGE_FONT_SCALE)
        val (last, bar) = lastRowAndBar()
        // The fixture's premise first, so the layout check below can never pass on a bar that did not grow.
        assertTrue(
            "undo bar $bar is ${bar.bottom - bar.top} tall at font scale $LARGE_FONT_SCALE: it did not grow past 52dp",
            bar.bottom - bar.top > MsgrDimens.undoBarHeight + EDGE_TOLERANCE,
        )
        assertTrue("last row $last runs under the undo bar $bar", last.bottom <= bar.top + EDGE_TOLERANCE)
    }

    @Test
    fun atTheDefaultFontTheBarStaysAtFiftyTwoAndTheLastRowStillClearsIt() {
        // The boundary: a bar at its 52dp minimum keeps exactly the padding it always had.
        show(fontScale = 1f)
        val (last, bar) = lastRowAndBar()
        val height = bar.bottom - bar.top
        assertTrue(
            "undo bar $bar is $height tall at the default font",
            height - MsgrDimens.undoBarHeight <= EDGE_TOLERANCE,
        )
        assertTrue("last row $last runs under the undo bar $bar", last.bottom <= bar.top + EDGE_TOLERANCE)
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
        const val NOW = 1_700_000_000_000L

        /** The folder named in the bar: 'Deleted "<name>". Chats kept in All.' takes two lines on a phone. */
        const val LONG_NAME = "Weekend plans with the whole extended family"

        /** A large accessibility font size, at which two lines of the bar's text no longer fit in 52dp. */
        const val LARGE_FONT_SCALE = 1.5f

        /** More chats than a phone screen holds, so the list scrolls and its last row reaches the bottom padding. */
        const val LIST_ROWS = 20

        /** Extra swipes after scrolling to the last row, so the list is at its very end. */
        const val END_SWIPES = 2

        /** Rounding slack for measured bounds. */
        val EDGE_TOLERANCE = 1.dp
    }
}
