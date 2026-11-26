package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.AddMembersFixture.AMIR
import app.msgr.android.AddMembersFixture.JONAS
import app.msgr.android.AddMembersFixture.MARA
import app.msgr.android.ui.group.AddMembersTab
import app.msgr.android.ui.group.AddMembersTags
import app.msgr.android.ui.group.LocalAddMembersListState
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.addMembersRowHeight
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-17.5-ANDROID's narrow regression assertion (nightly run 41019905554, incident 18fc7ff0), reproducible on ANY
 * device: the Add members picker laid out [CI_WIDTH] x [CI_HEIGHT] — CI's default 320x640 mdpi emulator, where the list
 * shows about four of the six contacts. Both tabs drew into one LazyColumn whose single scroll position is anchored to
 * its first visible item's KEY, so after a pick under Recent chats (first row Mara) the Contacts tab opened scrolled to
 * Mara, its fifth row, and Amir, Bea and Chen were above the viewport (CI: "could not find any node" for Amir's row). A
 * tall screen hides the defect: the whole Contacts list fits there, so the scroll clamps back to the top.
 *
 * Both halves run in every gate, like ChatListFolderMenuNarrowTest:
 * [theRegressionAssertionIsRedAgainstTheSharedScrollState] provides the pre-repair rule (one `rememberLazyListState()` for both tabs, verbatim from the fork point of MSGR-6.4)
 * through `LocalAddMembersListState` and requires the assertion to FAIL with CI's missing-Amir error;
 * [afterAPickUnderRecentChatsTheContactsTabOpensAtItsFirstContactAndRecentChatsAtItsOwn] runs the app's own rule,
 * `rememberAddMembersListState` (a state per tab), and requires it to PASS.
 *
 * Named `Group*` so `scripts/ci/ui-policy.json`'s ui/group feature (`app.msgr.android.*Group*`) selects it in focused
 * runs.
 */
@RunWith(AndroidJUnit4::class)
class GroupAddMembersTabScrollTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = AddMembersFixture.Calls()

    private fun row(aci: String) = compose.onNodeWithTag(AddMembersTags.row(aci))

    private fun listBounds() = compose.onNodeWithTag(AddMembersTags.LIST).getUnclippedBoundsInRoot()

    /** The picker at CI's size; [listState], when given, replaces the app's scroll-state rule. */
    private fun show(listState: (@Composable (AddMembersTab) -> LazyListState)? = null) {
        compose.setContent {
            MsgrTheme {
                Box(modifier = Modifier.size(CI_WIDTH, CI_HEIGHT)) {
                    if (listState == null) {
                        AddMembersFixture.Content(calls)
                    } else {
                        CompositionLocalProvider(LocalAddMembersListState provides listState) {
                            AddMembersFixture.Content(calls)
                        }
                    }
                }
            }
        }
    }

    /** Picks Jonas under Recent chats, opens Contacts, and checks loudly that this height can discriminate. */
    private fun pickUnderRecentThenOpenContacts() {
        row(JONAS).performClick()
        compose.onNodeWithTag(AddMembersTags.TAB_CONTACTS).performClick()
        compose.waitForIdle()

        // Precondition, loudly: on this height a scroll anchored at Mara (Contacts row 5) leaves Amir (row 1) fully
        // above the viewport. If the picker's chrome ever shrinks enough for five rows to fit, this test no longer
        // discriminates and says so.
        val list = listBounds()
        val height = list.bottom - list.top
        assertTrue(
            "the list $list is ${height.value}dp tall: five 64dp contact rows fit, so a scroll carried over from Recent " +
                "chats could not hide Amir here",
            height < MsgrDimens.addMembersRowHeight * CONTACTS_BEFORE_PRIYA,
        )
    }

    /** The regression assertion: the Contacts tab starts at its own first contact (pre-repair: no Amir node). */
    private fun assertContactsOpensAtAmir() {
        val list = listBounds()
        row(AMIR).assertExists()
        val amir = row(AMIR).getUnclippedBoundsInRoot()
        assertTrue("Amir $amir is not the first row at the top of the list $list", (amir.top - list.top).value in -1f..1f)
    }

    @Test
    fun theRegressionAssertionIsRedAgainstTheSharedScrollState() {
        // The fork point's rule: PeopleList's one call site remembered ONE state for both tabs.
        show { _ -> rememberLazyListState() }
        pickUnderRecentThenOpenContacts()

        val red = runCatching { assertContactsOpensAtAmir() }.exceptionOrNull()
        assertNotNull("the regression assertion passed against one scroll state shared by both tabs", red)
        assertTrue("the shared state failed with $red, not an AssertionError", red is AssertionError)
        assertTrue(
            "the shared state failed for another reason than CI's missing Amir row: $red",
            red?.message.orEmpty().contains(AddMembersTags.row(AMIR)),
        )
    }

    @Test
    fun afterAPickUnderRecentChatsTheContactsTabOpensAtItsFirstContactAndRecentChatsAtItsOwn() {
        show()
        pickUnderRecentThenOpenContacts()

        assertContactsOpensAtAmir()

        // And Recent chats opens at its own top too: back there, Mara is its first row at the top.
        compose.onNodeWithTag(AddMembersTags.TAB_RECENT).performClick()
        compose.waitForIdle()
        val recent = listBounds()
        row(MARA).assertExists()
        val mara = row(MARA).getUnclippedBoundsInRoot()
        assertTrue("Mara $mara is not the first row at the top of the list $recent", (mara.top - recent.top).value in -1f..1f)
    }

    private companion object {
        /** CI's default emulator (reactivecircus/android-emulator-runner, no profile): 320x640 at 160dpi. */
        val CI_WIDTH = 320.dp
        val CI_HEIGHT = 640.dp

        /** Amir, Bea, Chen, Jonas, Mara: the rows from the top of Contacts down to Mara, whose key the old list kept. */
        const val CONTACTS_BEFORE_PRIYA = 5
    }
}
