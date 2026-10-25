package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.chatlist.FolderMenuActions
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The folder chip's long-press haptic (MSGR-3.15-ANDROID), through the stateless [ChatListScreen] under a recording
 * [LocalHapticFeedback]: one LongPress tick when a user folder's menu opens by touch, none for a tap or for a long
 * press on a built-in chip; and every chip, built-in or not, takes keyboard focus and is selected by Enter or the
 * D-pad centre key without opening a menu (the gesture layer must not lose what selectable() gave). Also, from the
 * review: an open menu hides everything behind it from accessibility, and a count not yet read is left out of the
 * header. The physical buzz itself (and the 0.94 press scale) is a real-device check in docs/manual-tests.md — an
 * emulator has no actuator, and a graphicsLayer scale moves no semantics bounds.
 */
@RunWith(AndroidJUnit4::class)
class FolderChipHapticTest {
    @get:Rule
    val compose = createComposeRule()

    private val haptics = RecordingHaptics()
    private val opened = mutableListOf<String>()
    private val selections = mutableListOf<ChatFilter>()

    private fun show(counts: Map<String, Int>? = mapOf("Work" to 6)) {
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

                    override fun onFilterSelect(filter: ChatFilter) {
                        selections += filter
                    }

                    override fun onOpenRequests() = Unit

                    override fun onCamera() = Unit

                    override fun onMoreOptions() = Unit

                    override fun onEditFolders() = Unit
                }
            MsgrTheme {
                CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                    ChatListScreen(
                        ui =
                        ChatListUi(
                            rows = emptyList(),
                            folders = listOf("Work"),
                            filter = ChatFilter.All,
                            query = "",
                            folderCounts = counts,
                            folderMenu = menu,
                        ),
                        actions = actions,
                        formatter = ChatTimeFormatter(clock = { 0L }),
                    )
                }
            }
        }
    }

    private fun chip(filter: ChatFilter) = compose.onNode(hasTestTag(ChatListTags.chip(filter.key)))

    @Test
    fun aLongPressOnAUserFolderTicksOnceAndOpensItsMenu() {
        show()
        chip(ChatFilter.Folder("Work")).performTouchInput { longClick() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { opened.isNotEmpty() }
        assertEquals("menus opened", listOf("Work"), opened)
        assertEquals("haptics on menu open", listOf(HapticFeedbackType.LongPress), haptics.performed)
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).assertExists()
    }

    @Test
    fun aTapOrABuiltInLongPressTicksNothing() {
        show()
        chip(ChatFilter.Folder("Work")).performClick()
        chip(ChatFilter.All).performTouchInput { longClick() }
        chip(ChatFilter.Unread).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("menus opened", emptyList<String>(), opened)
        assertEquals("haptics", emptyList<HapticFeedbackType>(), haptics.performed)
    }

    @Test
    fun aLongPressOnABuiltInChipSelectsNothingOnRelease() {
        show()
        chip(ChatFilter.Unread).performTouchInput { longClick() }
        chip(ChatFilter.All).performTouchInput { longClick() }
        compose.waitForIdle()
        // onFilterSelect is called synchronously from the gesture, so after idle an empty record means it never ran.
        assertEquals("selections after built-in long presses", emptyList<ChatFilter>(), selections)
        assertEquals("menus opened", emptyList<String>(), opened)
        // Control: a tap on the same chip does reach onFilterSelect, so the long presses above were delivered to it.
        chip(ChatFilter.Unread).performClick()
        compose.waitForIdle()
        assertEquals("selections after a tap", listOf<ChatFilter>(ChatFilter.Unread), selections)
    }

    @Test
    fun theFolderOptionsActionOpensTheMenuWithoutATouchTick() {
        show()
        val action =
            chip(ChatFilter.Folder("Work"))
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .single { it.label == "Folder options" }
        compose.runOnIdle { action.action() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { opened.isNotEmpty() }
        assertEquals("menus opened", listOf("Work"), opened)
        // TalkBack gives its own feedback for an action; the chip's tick belongs to the touch long press only.
        assertEquals("haptics", emptyList<HapticFeedbackType>(), haptics.performed)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun everyChipTakesKeyboardFocusAndEnterOrDpadCentreSelectsItWithoutAMenu() {
        show()
        chip(ChatFilter.Unread).requestFocus()
        chip(ChatFilter.Unread).assertIsFocused()
        chip(ChatFilter.Unread).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals("selections after Enter on Unread", listOf<ChatFilter>(ChatFilter.Unread), selections)
        chip(ChatFilter.Folder("Work")).requestFocus()
        chip(ChatFilter.Folder("Work")).assertIsFocused()
        chip(ChatFilter.Folder("Work")).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals(
            "selections after D-pad centre on Work",
            listOf(ChatFilter.Unread, ChatFilter.Folder("Work")),
            selections,
        )
        // A key selects; only the long press and the "Folder options" action open a folder's menu.
        assertEquals("menus opened", emptyList<String>(), opened)
        assertEquals("haptics", emptyList<HapticFeedbackType>(), haptics.performed)
    }

    @Test
    fun anOpenMenuHidesTheChatListBehindItFromAccessibility() {
        show()
        val hidden = hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        // Closed: nothing is hidden.
        chip(ChatFilter.All).assert(!hidden)
        chip(ChatFilter.Folder("Work")).performTouchInput { longClick() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { opened.isNotEmpty() }
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).assertExists()
        // Open: the header, search and chips behind the scrim are hidden; the card and the scrim are not.
        chip(ChatFilter.All).assert(hidden)
        chip(ChatFilter.Folder("Work")).assert(hidden)
        compose.onNode(hasTestTag(ChatListTags.SEARCH_FIELD)).assert(hidden)
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).assert(!hidden)
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).assert(!hidden)
    }

    @Test
    fun aCountNotYetReadIsLeftOutOfTheMenuHeader() {
        show(counts = null)
        chip(ChatFilter.Folder("Work")).performTouchInput { longClick() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { opened.isNotEmpty() }
        val inMenu = hasAnyAncestor(hasTestTag(ChatListTags.FOLDER_MENU))
        compose.onNode(hasText("Work") and inMenu).assertExists()
        // Neither "0 chats" nor any other count: the header holds the folder's name only.
        compose.onNode(hasText("chat", substring = true) and inMenu).assertDoesNotExist()
    }

    /** Records every haptic the composition asks for. */
    private class RecordingHaptics : HapticFeedback {
        val performed = mutableListOf<HapticFeedbackType>()

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            performed += hapticFeedbackType
        }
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
}
