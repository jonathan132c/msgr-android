package app.msgr.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.chatlist.ChatFoldersTags
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.FolderRecord
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Two of the review nits on the folder chip menu (MSGR-11.53-ANDROID, from MSGR-3.15-ANDROID), on a registered device
 * over a real msgr.db, opened the way a user opens it (a long press on a chip in MainActivity's shell):
 *  1. the menu is modal past the chat list's edge — no "New message" FAB, and the tab bar dimmed, hidden from TalkBack
 *     and closing the menu on a tap instead of switching tabs;
 *  2. an undo bar still on screen lies under the scrim — hidden from TalkBack, and a tap on its Undo closes the menu
 *     rather than restoring the folder.
 * Nit 3 (the two-line bar's padding) is [ChatListUndoBarPaddingTest]. Every wait is on the node or value it needs; the 5 s undo window runs on the pinned FolderUndoClock, so an Undo that
 * did nothing can only mean it was never delivered, never that the window ran out.
 */
@RunWith(AndroidJUnit4::class)
class ChatListMenuModalityTest {
    private val compose = createEmptyComposeRule()
    private val clock = ChatFoldersScreenTest.PinnedFolderClock()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(clock)
            .around(compose)

    private val now = System.currentTimeMillis()
    private val workIds = (1..6).map { "work-$it" }
    private val familyIds = (1..3).map { "family-$it" }

    /** A node hidden from accessibility itself or through an ancestor (what TalkBack skips). */
    private val hidden =
        SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility) or
            hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))

    private fun seedWorkAndFamily() {
        val rows =
            workIds.mapIndexed { i, id -> row(id, "Work chat ${i + 1}", "Work", i) } +
                familyIds.mapIndexed { i, id -> row(id, "Family chat ${i + 1}", "Family", workIds.size + i) }
        seedConversations(*rows.toTypedArray())
    }

    private fun row(
        id: String,
        title: String,
        folder: String?,
        age: Int,
    ) = ConversationRow(id = id, title = title, folder = folder, lastMessageAt = now - age * HOUR_MS)

    private fun chip(filter: ChatFilter): SemanticsMatcher = hasTestTag(ChatListTags.chip(filter.key))

    private fun inMenu(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(hasTestTag(ChatListTags.FOLDER_MENU))

    private fun inSheet(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(hasTestTag(ChatFoldersTags.DELETE_SHEET))

    /** A shell tab, as NavShellTest finds it. */
    private fun tab(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

    private fun launch(
        vararg chips: ChatFilter,
        block: () -> Unit,
    ) {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            chips.forEach { compose.awaitNode(chip(it)) }
            // MSGR-11.154-ANDROID: the bar draws no tab until msgr.db's Stories switch is read.
            TABS.forEach { compose.awaitNode(tab(it)) }
            block()
        }
    }

    private fun openMenu(
        folder: ChatFilter,
        count: String,
    ) {
        compose.onNode(chip(folder)).performScrollTo().performTouchInput { longClick() }
        compose.awaitNode(hasTestTag(ChatListTags.FOLDER_MENU))
        compose.awaitNode(inMenu(hasText(count)))
    }

    private fun confirmDelete(
        folder: ChatFilter.Folder,
        count: String,
    ) {
        openMenu(folder, count)
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_DELETE)).performClick()
        compose.awaitNode(inSheet(hasText("Delete \"${folder.name}\"?")))
        compose.onNode(inSheet(hasText("Delete folder") and hasClickAction())).performClick()
        compose.awaitNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR))
        compose.awaitNoNode(chip(folder))
    }

    // Nit 1: the scrim and the TalkBack modality stopped at the chat list's edge.

    @Test
    fun anOpenMenuTakesTheFabAwayAndDimsHidesAndGuardsTheTabBar() {
        seedWorkAndFamily()
        launch(WORK, FAMILY) {
            val before = folderRecords()
            val stored = settings().selectedFolderChip()
            // Closed (the boundary): the FAB is there and the tabs are reachable.
            compose.onNode(hasContentDescription("New message")).assertIsDisplayed()
            TABS.forEach { compose.onNode(tab(it)).assert(!hidden) }

            openMenu(WORK, "6 chats")
            // Gone, not merely dimmed: nothing to reach or tap behind the menu.
            compose.awaitNoNode(hasContentDescription("New message"))
            // The tab bar stays laid out (the list does not jump) but TalkBack skips every tab.
            TABS.forEach { compose.onNode(tab(it)).assert(hidden) }
            // Measured: the shell's dim covers every tab, and meets the screen's scrim with no undimmed band.
            val shellScrim = compose.onNode(hasTestTag(ChatListTags.SHELL_MENU_SCRIM)).getBoundsInRoot()
            val screenScrim = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).getBoundsInRoot()
            TABS.forEach { label ->
                val bounds = compose.onNode(tab(label)).getBoundsInRoot()
                assertTrue(
                    "tab $label $bounds is not under the shell scrim $shellScrim",
                    bounds.top >= shellScrim.top &&
                        bounds.bottom <= shellScrim.bottom &&
                        bounds.left >= shellScrim.left &&
                        bounds.right <= shellScrim.right,
                )
            }
            assertTrue(
                "an undimmed band between the screen scrim $screenScrim and the shell scrim $shellScrim",
                shellScrim.top - screenScrim.bottom <= EDGE_TOLERANCE,
            )

            // A tap where "Calls" is drawn closes the menu and stays on Chats.
            compose.onNode(tab("Calls")).performClick()
            compose.awaitNoNode(hasTestTag(ChatListTags.FOLDER_MENU))
            compose.onNode(heading("Chats")).assertIsDisplayed()
            compose.onNode(tab("Chats")).assertIsSelected()
            assertEquals("folders after a tab-bar tap", before, folderRecords())
            assertEquals("Work's chats after a tab-bar tap", workIds.toSet(), idsIn("Work"))
            compose.onNode(chip(ChatFilter.All)).assertIsSelected()
            assertEquals("persisted chip after a tab-bar tap", stored, settings().selectedFolderChip())

            // Closed again: the FAB is back and the tabs are reachable.
            compose.awaitNode(hasContentDescription("New message"))
            compose.awaitNoNode(hasTestTag(ChatListTags.SHELL_MENU_SCRIM))
            TABS.forEach { compose.onNode(tab(it)).assert(!hidden) }
        }
    }

    // Nit 2: an undo bar still on screen was drawn above the scrim, undimmed and reachable.

    @Test
    fun anUndoBarUnderAnOpenMenuIsHiddenAndItsUndoTapClosesTheMenuOnly() {
        seedWorkAndFamily()
        launch(WORK, FAMILY) {
            confirmDelete(WORK, "6 chats")
            compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).assert(!hidden)
            // A second menu while Work's 5 s window (pinned) is still open.
            openMenu(FAMILY, "3 chats")
            compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).assert(hidden)

            // A tap at Undo's centre lands on the scrim drawn over the bar: the menu closes, Work stays deleted.
            undoButton().performClick()
            compose.awaitNoNode(hasTestTag(ChatListTags.FOLDER_MENU))
            compose.waitForIdle()
            // The controller drops the bar synchronously on Undo, so a bar still shown means Undo never ran.
            compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).assertIsDisplayed()
            assertEquals("folders after the tap", listOf(FolderRecord("Family", 0)), folderRecords())
            compose.onNode(chip(WORK)).assertDoesNotExist()

            // Menu closed: the bar is reachable again, and Undo inside the still-open window restores Work.
            compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).assert(!hidden)
            undoButton().performClick()
            compose.awaitNode(chip(WORK))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { folderRecords().firstOrNull()?.name == "Work" }
            assertEquals("Work's chats after undo", workIds.toSet(), idsIn("Work"))
        }
    }

    // Nit 3 (the two-line bar's padding) is ChatListUndoBarPaddingTest, over the stateless screen at a large font.

    private fun undoButton() = compose.onNode(
        hasText("Undo") and hasClickAction() and hasAnyAncestor(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)),
    )

    private fun settings(): MsgrSettingsStore = MsgrSettingsStore.get(targetContext())

    // The DAO is fetched first: conversationDao() itself blocks on the single-writer dispatcher.
    private fun folderRecords(): List<FolderRecord> {
        val dao = conversationDao()
        return runBlocking { withContext(MsgrDb.dispatcher) { dao.folderRecordsNow() } }
    }

    private fun idsIn(folder: String): Set<String> {
        val dao = conversationDao()
        return runBlocking { withContext(MsgrDb.dispatcher) { dao.conversationsInFolderNow(folder) } }
    }

    private companion object {
        val WORK = ChatFilter.Folder("Work")
        val FAMILY = ChatFilter.Folder("Family")
        val TABS = listOf("Chats", "Calls", "Stories", "Settings")

        /** Rounding slack for measured bounds. */
        val EDGE_TOLERANCE: Dp = 1.dp
    }
}
