package app.msgr.android

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.chatlist.ChatFoldersTags
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.FolderUndoClock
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
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * The Chat folders screen (MSGR-3.14-ANDROID) on a registered device over a real msgr.db: migration 0002's Work
 * (position 0) and Family (1), with six chats filed in Work and three in Family through ConversationDao. Reached the
 * way a user reaches it — "Edit folders" on the chat list. Database state is read back separately from what is on
 * screen; every wait is on the node or row it needs, and the 5 s undo window runs on a pinned clock that a test
 * moves, never on a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ChatFoldersScreenTest {
    private val compose = createEmptyComposeRule()
    private val clock = PinnedFolderClock()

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

    private fun onScreen(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(hasTestTag(ChatFoldersTags.SCREEN))

    private fun button(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

    private fun chip(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

    /** Launches the app, waits for the chat list's chips, and taps "Edit folders". */
    private fun openFolders(block: () -> Unit) {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            compose.awaitNode(chip("Work"))
            compose.onNode(hasContentDescription("Edit folders")).performScrollTo().performClick()
            compose.awaitNode(heading("Chat folders"))
            compose.awaitNode(hasTestTag(ChatFoldersTags.row("Family")))
            block()
        }
    }

    private fun SemanticsNodeInteraction.assertFortyFourDp(): SemanticsNodeInteraction = assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)

    private fun askDeleteWork() {
        compose.onNode(hasContentDescription("Delete Work")).performClick()
        compose.awaitNode(hasText("Delete \"Work\"?"))
    }

    @Test
    fun editFoldersShowsEveryRowAndOnlyUserFoldersHaveActionsAtFortyFourDp() {
        openFolders {
            // The counts come from their own Flow; wait for them rather than read a first frame's "0 chats".
            compose.awaitNode(onScreen(hasText("6 chats")))
            listOf("Chat folders", "All chats", "Unread", "Work", "Family").forEach {
                compose.onNode(onScreen(hasText(it))).assertExists()
            }
            compose.onNode(onScreen(hasText("Always first, can't be removed"))).assertExists()
            compose.onNode(onScreen(hasText("Built-in filter, can't be removed"))).assertExists()
            compose.onNode(onScreen(hasText("6 chats"))).assertExists()
            compose.onNode(onScreen(hasText("3 chats"))).assertExists()
            // The built-in rows carry no actions at all.
            listOf("All chats", "Unread").forEach { builtIn ->
                listOf("Delete", "Edit").forEach { verb ->
                    compose.onNode(hasContentDescription("$verb $builtIn")).assertDoesNotExist()
                }
            }
            // Measured, laid-out bounds of every action node — not just their presence. (MSGR-11.49-ANDROID: the
            // reorder glyph is no longer an action; see nothingOffersADragToReorderThatDoesNothing.)
            val actions =
                listOf("Back to chats") +
                    listOf("Work", "Family").flatMap { listOf("Edit $it", "Delete $it") }
            actions.forEach { compose.onNode(hasContentDescription(it)).performScrollTo().assertFortyFourDp() }
            compose.onNode(button("Create folder")).performScrollTo().assertIsDisplayed().assertFortyFourDp()
        }
    }

    @Test
    fun cancelLeavesWorkAndItsSixChatsUnchanged() {
        openFolders {
            askDeleteWork()
            compose.onNode(hasText("The folder is removed. Its chats stay in All chats.")).assertIsDisplayed()
            compose.onNode(button("Delete folder")).assertFortyFourDp()
            compose.onNode(button("Cancel")).assertFortyFourDp().performClick()
            compose.awaitNoNode(hasTestTag(ChatFoldersTags.DELETE_SHEET))

            assertEquals("folders after Cancel", FolderRecord("Work", 0), folderRecords().first())
            assertEquals("Work's chats after Cancel", workIds.toSet(), idsIn("Work"))
            compose.onNode(hasTestTag(ChatFoldersTags.row("Work"))).assertIsDisplayed()
            compose.onNode(hasTestTag(ChatFoldersTags.UNDO_BAR)).assertDoesNotExist()
        }
    }

    @Test
    fun deleteFolderUnfilesTheChatsRemovesTheChipAndShowsDeletedWork() {
        openFolders {
            askDeleteWork()
            compose.onNode(button("Delete folder")).performClick()

            compose.awaitNoNode(hasTestTag(ChatFoldersTags.row("Work")))
            compose.awaitNode(hasTestTag(ChatFoldersTags.UNDO_BAR))
            compose.onNode(hasText("Deleted \"Work\"")).assertIsDisplayed()
            compose.onNode(button("Undo")).assertFortyFourDp()
            // Database truth, apart from the screen: the folder row is gone, every chat survives un-filed.
            assertEquals("folders after delete", listOf(FolderRecord("Family", 0)), folderRecords())
            val stored = storedConversations().associateBy { it.id }
            workIds.forEach { id ->
                val conversation = stored[id]
                assertTrue("conversation $id was deleted with its folder", conversation != null)
                assertEquals("$id's folder after delete", null, conversation?.folder)
            }

            compose.onNode(hasContentDescription("Back to chats")).performClick()
            compose.awaitNode(heading("Chats"))
            compose.awaitNode(chip("Family"))
            compose.awaitNoNode(chip("Work"))
            // Under All, every one of the six is listed.
            workIds.forEach { compose.scrollListToNode(ChatListTags.LIST, chatRow(it)) }
        }
    }

    @Test
    fun deletingTheSelectedChipSelectsAndPersistsAll() {
        MsgrSettingsStore.get(targetContext()).setSelectedFolderChip(ChatFilter.Folder("Work").key)
        openFolders {
            askDeleteWork()
            compose.onNode(button("Delete folder")).performClick()
            compose.awaitNode(hasTestTag(ChatFoldersTags.UNDO_BAR))

            // The persisted value is the load-bearing check: the chat list already shows All for a missing folder
            // without writing anything, so only the store read tells a persisted fallback from a visual one.
            val settings = MsgrSettingsStore.get(targetContext())
            compose.waitUntil(ASYNC_TIMEOUT_MS) { settings.selectedFolderChip() == ChatFilter.All.key }
            compose.onNode(hasContentDescription("Back to chats")).performClick()
            compose.awaitNode(chip("All"))
            compose.onNode(chip("All")).assertIsSelected()
            assertEquals("persisted chip", ChatFilter.All.key, settings.selectedFolderChip())
        }
    }

    @Test
    fun undoInsideTheWindowBringsWorkBackFirstWithTheSameSixChats() {
        openFolders {
            askDeleteWork()
            compose.onNode(button("Delete folder")).performClick()
            compose.awaitNode(hasTestTag(ChatFoldersTags.UNDO_BAR))

            clock.now = clock.start + UNDO_WINDOW_MS - 1
            compose.onNode(button("Undo")).performClick()

            compose.awaitNode(hasTestTag(ChatFoldersTags.row("Work")))
            compose.awaitNoNode(hasTestTag(ChatFoldersTags.UNDO_BAR))
            compose.waitUntil(ASYNC_TIMEOUT_MS) { folderRecords().firstOrNull()?.name == "Work" }
            val restored = listOf(FolderRecord("Work", 0), FolderRecord("Family", 1))
            assertEquals("folders after undo", restored, folderRecords())
            assertEquals("Work's chats after undo", workIds.toSet(), idsIn("Work"))
            assertEquals("Family's chats after undo", familyIds.toSet(), idsIn("Family"))
        }
    }

    @Test
    fun onceTheWindowPassesTheDeletionStandsAndUndoIsGone() {
        openFolders {
            askDeleteWork()
            compose.onNode(button("Delete folder")).performClick()
            compose.awaitNode(hasTestTag(ChatFoldersTags.UNDO_BAR))

            clock.now = clock.start + UNDO_WINDOW_MS
            // The bar hides on the repository's own "window closed" answer, not on a timer in the test.
            compose.awaitNoNode(hasTestTag(ChatFoldersTags.UNDO_BAR))
            compose.onNode(button("Undo")).assertDoesNotExist()
            assertEquals("folders after the window", listOf(FolderRecord("Family", 0)), folderRecords())
            assertTrue("Work came back holding ${idsIn("Work")}", idsIn("Work").isEmpty())
        }
    }

    @Test
    fun theUndoBarIsOnScreenWithoutScrollingWhenFoldersOverflowTheViewport() {
        // MSGR-11.49-ANDROID nit 2: enough folders that the card alone is taller than the viewport.
        val extra = (1..EXTRA_FOLDERS).map { "Extra ${it.toString().padStart(2, '0')}" }
        val dao = conversationDao()
        runBlocking {
            withContext(MsgrDb.dispatcher) { extra.forEach { check(dao.createFolderNow(it)) { "$it not created" } } }
        }
        openFolders {
            compose.awaitNode(hasTestTag(ChatFoldersTags.row(extra.last())))
            askDeleteWork()
            compose.onNode(button("Delete folder")).performClick()
            compose.awaitNode(hasTestTag(ChatFoldersTags.UNDO_BAR))

            // Measured layout with no performScrollTo: the bar lies wholly inside the screen at its full height.
            val screen = compose.onNode(hasTestTag(ChatFoldersTags.SCREEN)).getBoundsInRoot()
            val bar = compose.onNode(hasTestTag(ChatFoldersTags.UNDO_BAR)).assertIsDisplayed().getBoundsInRoot()
            val inside = bar.top >= screen.top && bar.bottom <= screen.bottom
            assertTrue("undo bar $bar is not inside the screen $screen", inside)
            val shown = bar.bottom - bar.top
            assertTrue("undo bar $bar is clipped to $shown", shown >= MsgrDimens.undoBarHeight)
            compose.onNode(button("Undo")).assertIsDisplayed().assertFortyFourDp()

            // Scrolled to the very end, the column's reserved space keeps Create folder clear of the bar.
            compose
                .onNode(hasScrollAction() and hasAnyAncestor(hasTestTag(ChatFoldersTags.SCREEN)))
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, SCROLL_TO_END_PX) }
            val create = compose.onNode(button("Create folder")).assertIsDisplayed().getBoundsInRoot()
            assertTrue("Create folder $create is under the undo bar $bar", create.bottom <= bar.top)
        }
    }

    @Test
    fun aRefusedNameIsTheFieldsOwnAnnouncedError() {
        // MSGR-11.49-ANDROID nit 3: the refusal is tied to the field, not a detached line under it.
        val message = "Enter a name for the folder"
        openFolders {
            compose.onNode(button("Create folder")).performScrollTo().performClick()
            compose.awaitNode(hasTestTag(ChatFoldersTags.NAME_FIELD))
            compose.onNode(button("Save")).performClick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose.onAllNodes(hasText(message), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }

            // The field itself is in error (read by TalkBack with the field), and the message is its supporting text.
            compose
                .onNode(hasTestTag(ChatFoldersTags.NAME_FIELD))
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            val supporting = hasText(message) and hasAnyAncestor(hasTestTag(ChatFoldersTags.NAME_FIELD))
            compose
                .onNode(supporting, useUnmergedTree = true)
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            // Nothing was written: no folder named blank.
            assertEquals("folders after a refused Save", listOf("Work", "Family"), folderRecords().map { it.name })
        }
    }

    @Test
    fun nothingOffersADragToReorderThatDoesNothing() {
        // MSGR-11.49-ANDROID nit 4: reorder is not implemented, so neither the intro nor a row may offer it.
        openFolders {
            compose.awaitNode(onScreen(hasText("Deleting a folder never deletes the chats in it.")))
            compose.onNode(onScreen(hasText("Drag to reorder", substring = true))).assertDoesNotExist()
            compose
                .onAllNodes(hasContentDescription("Reorder", substring = true), useUnmergedTree = true)
                .assertCountEquals(0)
            // A user folder's row holds exactly two actions, Edit and Delete; the drawn glyph is no node at all.
            listOf("Work", "Family").forEach { name ->
                val inRow = hasClickAction() and hasAnyAncestor(hasTestTag(ChatFoldersTags.row(name)))
                compose.onAllNodes(inRow, useUnmergedTree = true).assertCountEquals(2)
            }
        }
    }

    // The DAO is fetched first: conversationDao() itself blocks on the single-writer dispatcher, so calling it from
    // inside a block already on that dispatcher would wait on itself.
    private fun folderRecords(): List<FolderRecord> {
        val dao = conversationDao()
        return runBlocking { withContext(MsgrDb.dispatcher) { dao.folderRecordsNow() } }
    }

    private fun idsIn(folder: String): Set<String> {
        val dao = conversationDao()
        return runBlocking { withContext(MsgrDb.dispatcher) { dao.conversationsInFolderNow(folder) } }
    }

    /** Pins [FolderUndoClock] for one test and restores the wall clock after it. */
    class PinnedFolderClock : ExternalResource() {
        val start = 1_700_000_000_000L

        @Volatile
        var now: Long = start

        override fun before() {
            now = start
            FolderUndoClock.now = { now }
        }

        override fun after() {
            FolderUndoClock.now = System::currentTimeMillis
        }
    }

    private companion object {
        const val UNDO_WINDOW_MS = 5_000L

        /** Folders added beside Work and Family so the card overflows any phone viewport (22 rows of 56dp+). */
        const val EXTRA_FOLDERS = 20

        /** A scroll far past any column's end; ScrollBy stops at the end. */
        const val SCROLL_TO_END_PX = 100_000f
    }
}
