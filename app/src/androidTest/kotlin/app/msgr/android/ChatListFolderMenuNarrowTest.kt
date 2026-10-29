package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.chatlist.FolderMenuActions
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-17.3-ANDROID's narrow regression assertion, reproducible on ANY device: the stateless [ChatListScreen] laid out
 * [NARROW_WIDTH] wide — the width of CI's default 320x640 mdpi emulator, where Android Release run 40179513911 went
 * red — so the gate's instrumented run on Medium Phone (411dp, where the fork point's pin also passes) still sees the
 * clamped card. The card's width rule reads the screen's own constraints (FolderChipMenu's BoxWithConstraints), so a
 * 320dp parent is a 320dp screen to it.
 *
 * Both halves run in the same test, from the same measured bounds: the fork point's assertion, copied verbatim from
 * `longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt` before the repair, must FAIL (the red CI observed:
 * `left=68.0.dp` vs the chip's `left=78.0.dp`), and the repaired assertion must PASS (the green).
 */
@RunWith(AndroidJUnit4::class)
class ChatListFolderMenuNarrowTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun showAt(width: Dp) {
        compose.setContent {
            var menu by remember { mutableStateOf<String?>(null) }
            val actions =
                object : ChatListActions {
                    override val row: ChatRowActions = NoRowActions

                    override val folderMenu: FolderMenuActions =
                        object : FolderMenuActions by FolderMenuActions.None {
                            override fun open(name: String) {
                                opened += name
                                menu = name
                            }

                            override fun dismiss() {
                                menu = null
                            }
                        }

                    override fun onQueryChange(query: String) = Unit

                    override fun onFilterSelect(filter: ChatFilter) = Unit

                    override fun onOpenRequests() = Unit

                    override fun onCamera() = Unit

                    override fun onMoreOptions() = Unit

                    override fun onEditFolders() = Unit
                }
            MsgrTheme {
                Box(modifier = Modifier.width(width).fillMaxHeight()) {
                    ChatListScreen(
                        ui =
                        ChatListUi(
                            rows = emptyList(),
                            folders = listOf("Work", "Family"),
                            filter = ChatFilter.All,
                            query = "",
                            folderCounts = mapOf("Work" to 6, "Family" to 3),
                            folderMenu = menu,
                        ),
                        actions = actions,
                        formatter = ChatTimeFormatter(clock = { 0L }),
                    )
                }
            }
        }
    }

    @Test
    fun onA320dpScreenTheForkPointPinIsRedAndTheRepairedPinIsGreen() {
        showAt(NARROW_WIDTH)
        compose.onNode(hasTestTag(ChatListTags.chip(WORK.key))).performTouchInput { longClick() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { opened.isNotEmpty() }
        compose.awaitNode(hasTestTag(ChatListTags.FOLDER_MENU))
        val work = compose.onNode(hasTestTag(ChatListTags.chip(WORK.key))).getBoundsInRoot()
        val menu = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).getBoundsInRoot()
        val screen = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).getBoundsInRoot()

        // Precondition, loudly: the layout really is CI's width, and a 232dp card does not fit at the Work chip there.
        // If the chip row ever moves Work far enough left, this test no longer discriminates and says so.
        assertTrue(
            "screen $screen is not ${NARROW_WIDTH.value}dp wide",
            ((screen.right - screen.left) - NARROW_WIDTH).value in -1f..1f,
        )
        assertTrue(
            "the card fits at the Work chip $work on $screen, so the fork point's pin cannot go red here",
            work.left + MsgrDimens.folderMenuWidth > screen.right - MsgrDimens.folderMenuEdgeInset + 1.dp,
        )

        // Red: the fork point's assertion, verbatim, against the measured geometry.
        val red =
            runCatching {
                assertTrue("menu $menu does not start at the Work chip $work", (menu.left - work.left).value in -1f..1f)
            }.exceptionOrNull()
        assertNotNull("the fork point's card-left pin passed on a ${NARROW_WIDTH.value}dp screen: $menu vs $work", red)
        assertTrue("the fork point's pin failed with $red, not an AssertionError", red is AssertionError)

        // Green: the repaired assertion (ChatListFolderMenuTest's), and the clamp CI measured (320 - 232 - 20 = 68dp).
        val expectedLeft = expectedMenuLeft(chipLeft = work.left, screen = screen)
        assertTrue(
            "menu $menu does not start at ${expectedLeft.value}dp for the Work chip $work on the screen $screen",
            (menu.left - expectedLeft).value in -1f..1f,
        )
        val clamped = screen.right - MsgrDimens.folderMenuEdgeInset - MsgrDimens.folderMenuWidth
        assertTrue("menu $menu is not clamped to ${clamped.value}dp", (menu.left - clamped).value in -1f..1f)
        assertTrue(
            "menu $menu does not span the Work chip $work",
            menu.left <= work.left + 1.dp && menu.right >= work.right,
        )
        assertTrue("menu $menu is not below the Work chip $work", menu.top >= work.bottom)
        assertTrue("menu $menu leaves the screen $screen", menu.left >= screen.left && menu.right <= screen.right)
    }

    /** The repaired test's rule (ChatListFolderMenuTest.expectedMenuLeft): at the chip, kept inside the 20dp sides. */
    private fun expectedMenuLeft(
        chipLeft: Dp,
        screen: DpRect,
    ): Dp {
        val leftmost = screen.left + MsgrDimens.folderMenuEdgeInset
        val rightmost = maxOf(leftmost, screen.right - MsgrDimens.folderMenuEdgeInset - MsgrDimens.folderMenuWidth)
        return chipLeft.coerceIn(leftmost, rightmost)
    }

    private object NoRowActions : ChatRowActions {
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

    private companion object {
        /** CI's default emulator (reactivecircus/android-emulator-runner, no profile): 320x640 at 160dpi. */
        val NARROW_WIDTH = 320.dp
        val WORK = ChatFilter.Folder("Work")
    }
}
