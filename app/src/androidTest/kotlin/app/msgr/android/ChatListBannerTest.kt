package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The message-request banner (MSGR-11.7-ANDROID) on the pure ChatListScreen: 56dp at the default font scale, and
 * tall enough at a large font scale that its subtitle is not clipped. No DB, no activity.
 */
@RunWith(AndroidJUnit4::class)
class ChatListBannerTest {
    @get:Rule
    val compose = createComposeRule()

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

    private val ui =
        ChatListUi(
            rows = listOf(ConversationRow(id = "stranger", title = "Unknown", request = true, lastMessageAt = 0L)),
            folders = emptyList(),
            filter = ChatFilter.All,
            query = "",
        )

    private fun render(fontScale: Float) {
        compose.setContent {
            MsgrTheme {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, fontScale = fontScale)) {
                    ChatListScreen(ui = ui, actions = noActions, formatter = ChatTimeFormatter())
                }
            }
        }
    }

    @Test
    fun theBannerIsFiftySixDpAtTheDefaultFontScale() {
        render(fontScale = 1f)
        compose.onNode(hasTestTag(ChatListTags.REQUEST_BANNER)).assertIsDisplayed().assertHeightIsAtLeast(56.dp)
    }

    @Test
    fun theBannerGrowsToKeepItsSubtitleInsideAtTwiceTheFontScale() {
        render(fontScale = 2f)
        val banner = compose.onNode(hasTestTag(ChatListTags.REQUEST_BANNER)).assertIsDisplayed().getBoundsInRoot()
        val subtitle =
            compose
                .onNode(hasText("Accept, block or report before they see anything"), useUnmergedTree = true)
                .assertIsDisplayed()
                .getBoundsInRoot()
        // A fixed 56dp card centres the grown text column and clips its subtitle below the card's bottom edge.
        assertTrue(
            "subtitle bottom ${subtitle.bottom} is below banner bottom ${banner.bottom}",
            subtitle.bottom <= banner.bottom,
        )
        assertTrue("subtitle top ${subtitle.top} is above banner top ${banner.top}", subtitle.top >= banner.top)
    }
}
