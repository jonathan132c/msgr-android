package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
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
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.chatlist.ChatFoldersTags
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.theme.MsgrDimens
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
 * The folder chip menu (MSGR-3.15-ANDROID) on a registered device over a real msgr.db: migration 0002's Work (position
 * 0) and Family (1), six chats filed in Work and three in Family through ConversationDao, opened the way a user opens
 * it — a long press on the Work chip, or TalkBack's "Folder options" action. Database and settings state is read back
 * apart from the screen; every wait is on the node, row or value it needs, and the 5 s undo window runs on the pinned
 * FolderUndoClock, never on a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ChatListFolderMenuTest {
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

    private fun seed() {
        val rows =
            workIds.mapIndexed { i, id -> row(id, "Work chat ${i + 1}", "Work", i) } +
                familyIds.mapIndexed { i, id -> row(id, "Family chat ${i + 1}", "Family", workIds.size + i) }
        seedConversations(*rows.toTypedArray())
    }

    private fun row(
        id: String,
        title: String,
        folder: String,
        age: Int,
    ) = ConversationRow(id = id, title = title, folder = folder, lastMessageAt = now - age * HOUR_MS)

    private fun chip(filter: ChatFilter): SemanticsMatcher = hasTestTag(ChatListTags.chip(filter.key))

    private fun inMenu(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(hasTestTag(ChatListTags.FOLDER_MENU))

    private fun inSheet(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(hasTestTag(ChatFoldersTags.DELETE_SHEET))

    private fun launch(block: (ActivityScenario<MainActivity>) -> Unit) {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            compose.awaitNode(chip(WORK))
            compose.awaitNode(chip(FAMILY))
            block(scenario)
        }
    }

    private fun longPress(filter: ChatFilter) {
        compose.onNode(chip(filter)).performScrollTo().performTouchInput { longClick() }
    }

    /** Long-presses Work and waits for its menu, header count included (the counts come from their own Flow). */
    private fun openWorkMenu() {
        longPress(WORK)
        compose.awaitNode(hasTestTag(ChatListTags.FOLDER_MENU))
        compose.awaitNode(inMenu(hasText("6 chats")))
    }

    private fun assertWorkMenuShown() {
        compose.onNode(inMenu(hasText("Work"))).assertIsDisplayed()
        compose.onNode(inMenu(hasText("6 chats"))).assertIsDisplayed()
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_EDIT) and hasText("Edit folder")).assertIsDisplayed()
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_REORDER) and hasText("Reorder folders")).assertIsDisplayed()
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_DELETE) and hasText("Delete folder")).assertIsDisplayed()
    }

    private fun confirmDeleteWork() {
        openWorkMenu()
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_DELETE)).performClick()
        compose.awaitNode(inSheet(hasText("Delete \"Work\"?")))
        compose.awaitNoNode(hasTestTag(ChatListTags.FOLDER_MENU))
        compose.onNode(inSheet(hasText("Delete folder") and hasClickAction())).performClick()
        compose.awaitNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR))
    }

    // AC1

    @Test
    fun longPressOnWorkOpensItsMenuUnderTheChipWithoutSelectingIt() {
        launch {
            compose.onNode(chip(ChatFilter.All)).assertIsSelected()
            val stored = settings().selectedFolderChip()
            openWorkMenu()
            assertWorkMenuShown()
            // Measured selection state: the long press opened the menu and selected nothing.
            compose.onNode(chip(ChatFilter.All)).assertIsSelected()
            compose.onNode(chip(WORK)).assertIsNotSelected()
            assertEquals("persisted chip after a long press", stored, settings().selectedFolderChip())
            // Measured layout: the card hangs under the Work chip, inside the screen's 20dp sides.
            val work = compose.onNode(chip(WORK)).getBoundsInRoot()
            val menu = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).getBoundsInRoot()
            val screen = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).getBoundsInRoot()
            assertTrue("menu $menu is not below the Work chip $work", menu.top >= work.bottom)
            // MSGR-17.3: the card starts at the chip's left edge only where a 232dp card fits there; on a narrower
            // screen (CI's default 320dp emulator puts Work at 78dp, so 78 + 232 > 320 - 20) it is clamped to the
            // right inset. The expected left is the screen-independent rule, never a single device's geometry.
            val expectedLeft = expectedMenuLeft(chipLeft = work.left, screen = screen)
            assertTrue(
                "menu $menu does not start at ${expectedLeft.value}dp for the Work chip $work on the screen $screen",
                (menu.left - expectedLeft).value in -1f..1f,
            )
            assertTrue(
                "menu $menu does not span the Work chip $work",
                menu.left <= work.left + 1.dp && menu.right >= work.right,
            )
            val width = menu.right - menu.left
            assertTrue("menu $menu is $width wide", (width - MsgrDimens.folderMenuWidth).value in -1f..1f)
            assertTrue("menu $menu leaves the screen $screen", menu.left >= screen.left && menu.right <= screen.right)
        }
    }

    @Test
    fun aMenuForAChipAtTheRowsRightEdgeIsKeptInsideTheScreen() {
        val extra = (1..EXTRA_FOLDERS).map { "Extra ${it.toString().padStart(2, '0')}" }
        val dao = conversationDao()
        runBlocking {
            withContext(MsgrDb.dispatcher) { extra.forEach { check(dao.createFolderNow(it)) { "$it not created" } } }
        }
        launch {
            val last = ChatFilter.Folder(extra.last())
            compose.awaitNode(chip(last))
            longPress(last)
            compose.awaitNode(hasTestTag(ChatListTags.FOLDER_MENU))
            compose.awaitNode(inMenu(hasText("0 chats")))
            val pressed = compose.onNode(chip(last)).getBoundsInRoot()
            val menu = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).getBoundsInRoot()
            val screen = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).getBoundsInRoot()
            // The boundary itself: hung from the chip's left edge, the card would cross the screen's right side.
            assertTrue(
                "chip $pressed is not near enough the right edge to need clamping",
                pressed.left + MsgrDimens.folderMenuWidth > screen.right - MsgrDimens.folderMenuEdgeInset,
            )
            assertTrue(
                "menu $menu crosses the screen's 20dp right side ($screen)",
                menu.right <= screen.right - MsgrDimens.folderMenuEdgeInset,
            )
            assertTrue("menu $menu starts off screen", menu.left >= screen.left)
            assertTrue("menu $menu is not below the chip $pressed", menu.top >= pressed.bottom)
        }
    }

    // AC2

    @Test
    fun aTapOnFamilySelectsItAndOpensNoMenu() {
        launch {
            compose.onNode(chip(FAMILY)).performScrollTo().performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { settings().selectedFolderChip() == FAMILY.key }
            compose.onNode(chip(FAMILY)).assertIsSelected()
            compose.onNode(chip(ChatFilter.All)).assertIsNotSelected()
            compose.waitForIdle()
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).assertDoesNotExist()
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).assertDoesNotExist()
        }
    }

    // AC3

    @Test
    fun aLongPressOnAllOrUnreadDoesNothingAndTheyOfferNoFolderOptions() {
        launch {
            val stored = settings().selectedFolderChip()
            // A long press on a built-in chip does nothing: no menu, and no selection on release — neither on the
            // selected All nor on the unselected Unread.
            assertBuiltInLongPressDoesNothing(pressed = ChatFilter.All, selected = ChatFilter.All, stored = stored)
            assertBuiltInLongPressDoesNothing(pressed = ChatFilter.Unread, selected = ChatFilter.All, stored = stored)
            // The same with Unread selected: a long press on the unselected All leaves Unread selected and stored.
            compose.onNode(chip(ChatFilter.Unread)).performScrollTo().performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { settings().selectedFolderChip() == ChatFilter.Unread.key }
            compose.onNode(chip(ChatFilter.Unread)).assertIsSelected()
            assertBuiltInLongPressDoesNothing(
                pressed = ChatFilter.All,
                selected = ChatFilter.Unread,
                stored = ChatFilter.Unread.key,
            )
            // Nor does the accessibility surface offer the menu on them.
            listOf(ChatFilter.All, ChatFilter.Unread).forEach { builtIn ->
                assertEquals("folder options on ${builtIn.key}", emptyList<String>(), folderOptionLabels(builtIn))
            }
            // Control: the same gesture on a user folder does open its menu, so the long presses above were delivered.
            openWorkMenu()
        }
    }

    /**
     * Long-presses a built-in chip and checks nothing changed. The route sets the shown selection synchronously in
     * onFilterSelect before it launches the settings write, so an unchanged selection after the gesture has settled
     * (waitForIdle) means no select() ran and no write was launched; the stored value is read back as a second witness.
     */
    private fun assertBuiltInLongPressDoesNothing(
        pressed: ChatFilter,
        selected: ChatFilter,
        stored: String?,
    ) {
        longPress(pressed)
        compose.waitForIdle()
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).assertDoesNotExist()
        compose.onNode(chip(selected)).assertIsSelected()
        listOf(ChatFilter.All, ChatFilter.Unread).filter { it != selected }.forEach {
            compose.onNode(chip(it)).assertIsNotSelected()
        }
        assertEquals("persisted chip after a long press on ${pressed.key}", stored, settings().selectedFolderChip())
    }

    // AC4

    @Test
    fun aScrimTapClosesTheMenuAndChangesNothingElse() {
        launch {
            val before = folderRecords()
            val stored = settings().selectedFolderChip()
            openWorkMenu()
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).assert(hasContentDescription("Close folder options"))
            // A point on the scrim beside the card, from the measured bounds: the middle of the wider side band, at the
            // card's vertical middle. The card is always kept 20dp inside both screen sides, so that band exists on any
            // screen. MSGR-17.3: a fixed fraction of the scrim's height (0.9) landed on "Delete folder" on a 320x533dp
            // screen (scrim 24..428dp, card 186..391dp), so the dismiss tap is placed by the card it must miss, never by
            // one device's height.
            val menu = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).getBoundsInRoot()
            val scrim = compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).getBoundsInRoot()
            val leftBand = menu.left - scrim.left
            val rightBand = scrim.right - menu.right
            assertTrue(
                "no scrim band beside the menu $menu on the scrim $scrim to tap",
                maxOf(leftBand, rightBand) >= MsgrDimens.folderMenuEdgeInset - 1.dp,
            )
            val tapX = if (leftBand >= rightBand) leftBand / 2 else menu.right + rightBand / 2 - scrim.left
            val tapY = (menu.top + menu.bottom) / 2 - scrim.top
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).performTouchInput {
                click(Offset(tapX.toPx(), tapY.toPx()))
            }
            compose.awaitNoNode(hasTestTag(ChatListTags.FOLDER_MENU))
            assertNothingElseChanged(before, stored)
        }
    }

    @Test
    fun backClosesTheMenuAndChangesNothingElse() {
        launch { scenario ->
            val before = folderRecords()
            val stored = settings().selectedFolderChip()
            openWorkMenu()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.awaitNoNode(hasTestTag(ChatListTags.FOLDER_MENU))
            // Back closed only the menu: the chat list is still the screen.
            compose.onNode(heading("Chats")).assertIsDisplayed()
            assertNothingElseChanged(before, stored)
        }
    }

    private fun assertNothingElseChanged(
        before: List<FolderRecord>,
        stored: String?,
    ) {
        compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_SCRIM)).assertDoesNotExist()
        assertEquals("folders after closing the menu", before, folderRecords())
        assertEquals("Work's chats after closing the menu", workIds.toSet(), idsIn("Work"))
        listOf(ChatFilter.All, WORK, FAMILY, ChatFilter.Unread).forEach { compose.onNode(chip(it)).assertExists() }
        compose.onNode(chip(ChatFilter.All)).assertIsSelected()
        compose.onNode(chip(WORK)).assertIsNotSelected()
        assertEquals("persisted chip after closing the menu", stored, settings().selectedFolderChip())
        compose.onNode(hasTestTag(ChatFoldersTags.DELETE_SHEET)).assertDoesNotExist()
        compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).assertDoesNotExist()
    }

    // AC5

    @Test
    fun deleteFolderRemovesTheChipKeepsTheSixChatsUnderAllAndOffersUndo() {
        launch {
            confirmDeleteWork()
            compose.awaitNoNode(chip(WORK))
            // The exact copy of the chat list's bar, not the Folders screen's shorter one.
            compose
                .onNode(hasText("Deleted \"Work\". Chats kept in All.") and hasAnyAncestor(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)))
                .assertIsDisplayed()
            undoButton().assertIsDisplayed().assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
            // Measured: the bar sits above the "New message" FAB, not under it.
            val bar = compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).getBoundsInRoot()
            val fab = compose.onNode(hasContentDescription("New message")).getBoundsInRoot()
            assertTrue("undo bar $bar overlaps the FAB $fab", bar.bottom <= fab.top)
            // Database truth, apart from the screen: the folder is gone, every chat survives un-filed.
            assertEquals("folders after delete", listOf(FolderRecord("Family", 0)), folderRecords())
            val stored = storedConversations().associateBy { it.id }
            workIds.forEach { id ->
                assertTrue("conversation $id was deleted with its folder", stored[id] != null)
                assertEquals("$id's folder after delete", null, stored[id]?.folder)
            }
            // Presentation: under All (still selected), every one of the six is listed.
            compose.onNode(chip(ChatFilter.All)).assertIsSelected()
            (workIds + familyIds).forEach { compose.scrollListToNode(ChatListTags.LIST, chatRow(it)) }
        }
    }

    @Test
    fun undoAtFourThousandNineHundredNinetyNineMillisecondsPutsWorkBackInItsOldPlace() {
        launch {
            confirmDeleteWork()
            compose.awaitNoNode(chip(WORK))

            clock.now = clock.start + UNDO_WINDOW_MS - 1
            undoButton().performClick()

            compose.awaitNode(chip(WORK))
            compose.awaitNoNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { folderRecords().firstOrNull()?.name == "Work" }
            assertEquals(
                "folders after undo",
                listOf(FolderRecord("Work", 0), FolderRecord("Family", 1)),
                folderRecords(),
            )
            assertEquals("Work's chats after undo", workIds.toSet(), idsIn("Work"))
            assertEquals("Family's chats after undo", familyIds.toSet(), idsIn("Family"))
            // Its old place in the row, measured: All, Work, Family, Unread from left to right.
            val order = listOf(ChatFilter.All, WORK, FAMILY, ChatFilter.Unread)
            val lefts = order.map { compose.onNode(chip(it)).getBoundsInRoot().left }
            assertEquals("chip order after undo ($lefts)", lefts.sorted(), lefts)
        }
    }

    @Test
    fun atFiveThousandAndOneMillisecondsTheBarHidesAndTheDeletionStands() {
        launch {
            confirmDeleteWork()

            clock.now = clock.start + UNDO_WINDOW_MS + 1
            // The bar hides on the repository's own "window closed" answer, not on a timer in the test.
            compose.awaitNoNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR))
            compose.onNode(hasText("Undo") and hasClickAction()).assertDoesNotExist()
            assertEquals("folders after the window", listOf(FolderRecord("Family", 0)), folderRecords())
            assertTrue("Work came back holding ${idsIn("Work")}", idsIn("Work").isEmpty())
            compose.onNode(chip(WORK)).assertDoesNotExist()
        }
    }

    @Test
    fun deletingTheSelectedWorkChipSelectsAndPersistsAll() {
        settings().setSelectedFolderChip(WORK.key)
        launch {
            compose.onNode(chip(WORK)).assertIsSelected()
            confirmDeleteWork()
            // The persisted value is the load-bearing check: the list already shows All for a missing folder.
            compose.waitUntil(ASYNC_TIMEOUT_MS) { settings().selectedFolderChip() == ChatFilter.All.key }
            compose.awaitNoNode(chip(WORK))
            compose.onNode(chip(ChatFilter.All)).assertIsSelected()
        }
    }

    @Test
    fun cancelOnTheSheetDeletesNothing() {
        launch {
            openWorkMenu()
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_DELETE)).performClick()
            compose.awaitNode(inSheet(hasText("Delete \"Work\"?")))
            compose.onNode(inSheet(hasText("Cancel") and hasClickAction())).performClick()
            compose.awaitNoNode(hasTestTag(ChatFoldersTags.DELETE_SHEET))
            assertEquals("folders after Cancel", listOf(FolderRecord("Work", 0), FolderRecord("Family", 1)), folderRecords())
            assertEquals("Work's chats after Cancel", workIds.toSet(), idsIn("Work"))
            compose.onNode(chip(WORK)).assertExists()
            compose.onNode(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)).assertDoesNotExist()
        }
    }

    // AC6

    @Test
    fun talkBacksFolderOptionsActionOpensTheSameMenu() {
        launch {
            assertEquals("Work's custom actions", listOf("Folder options"), folderOptionLabels(WORK))
            val action =
                compose
                    .onNode(chip(WORK))
                    .fetchSemanticsNode()
                    .config[SemanticsActions.CustomActions]
                    .single { it.label == "Folder options" }
            compose.runOnIdle { action.action() }
            compose.awaitNode(hasTestTag(ChatListTags.FOLDER_MENU))
            compose.awaitNode(inMenu(hasText("6 chats")))
            assertWorkMenuShown()
            compose.onNode(chip(WORK)).assertIsNotSelected()
        }
    }

    // The menu's two navigation items (the artboard links both to the Folders screen).

    @Test
    fun editFolderAndReorderFoldersOpenChatFolders() {
        launch {
            openWorkMenu()
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_EDIT)).performClick()
            compose.awaitNode(heading("Chat folders"))
            compose.onNode(hasContentDescription("Back to chats")).performClick()
            compose.awaitNode(chip(WORK))
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU)).assertDoesNotExist()
            openWorkMenu()
            compose.onNode(hasTestTag(ChatListTags.FOLDER_MENU_REORDER)).performClick()
            compose.awaitNode(heading("Chat folders"))
        }
    }

    /**
     * Where the card's left edge belongs for a chip at [chipLeft] (MSGR-3.15's rule, MSGR-17.3): at the chip, kept inside
     * the [screen]'s 20dp sides. Equal to [chipLeft] whenever the 232dp card fits there, so a wide screen still pins
     * "starts at the chip" exactly, while a narrow one pins the clamped place instead of failing on its geometry.
     */
    private fun expectedMenuLeft(
        chipLeft: Dp,
        screen: DpRect,
    ): Dp {
        val leftmost = screen.left + MsgrDimens.folderMenuEdgeInset
        val rightmost = maxOf(leftmost, screen.right - MsgrDimens.folderMenuEdgeInset - MsgrDimens.folderMenuWidth)
        return chipLeft.coerceIn(leftmost, rightmost)
    }

    private fun undoButton() = compose.onNode(hasText("Undo") and hasClickAction() and hasAnyAncestor(hasTestTag(ChatListTags.FOLDER_UNDO_BAR)))

    private fun folderOptionLabels(filter: ChatFilter): List<String> = compose
        .onNode(chip(filter))
        .fetchSemanticsNode()
        .config
        .getOrNull(SemanticsActions.CustomActions)
        .orEmpty()
        .map { it.label }
        .filter { it == "Folder options" }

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
        const val UNDO_WINDOW_MS = 5_000L

        /** Folders after Family, so the row scrolls and its last folder chip sits at the screen's right edge. */
        const val EXTRA_FOLDERS = 6
    }
}
