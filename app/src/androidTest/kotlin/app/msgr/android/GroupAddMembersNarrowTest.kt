package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.AddMembersFixture.AMIR
import app.msgr.android.AddMembersFixture.BEA
import app.msgr.android.AddMembersFixture.CHEN
import app.msgr.android.AddMembersFixture.DAD
import app.msgr.android.AddMembersFixture.JONAS
import app.msgr.android.AddMembersFixture.MARA
import app.msgr.android.AddMembersFixture.PRIYA
import app.msgr.android.ui.group.AddMembersTags
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-17.7-ANDROID's narrow regression assertion, reproducible on ANY device: the Add members screen (MSGR-6.4) laid
 * out [NARROW_WIDTH] x [NARROW_HEIGHT] — CI's default 320x640 mdpi emulator, where Android Release run 41031314070 and
 * nightly run 41019905554 went red in `AddMembersScreenTest.jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts`
 * — so the gate's instrumented run on Medium Phone (411x914dp, where every row fits and the red cannot show) still sees
 * a list shorter than its rows.
 *
 * The red was the screen's, not the test's: the two tabs shared one LazyColumn scroll state, which keeps the first
 * visible item in place by its key across a data change. With Jonas selected the chips row shrinks the list, Recent
 * chats shows Mara first, and Contacts then opened scrolled to Mara — Amir, Bea and Chen above the fold, Amir's row not
 * even composed (`Failed to retrieve bounds of the node ... add_members_row_05000000-...`). Every check here is a
 * measured position against the list's own measured top, never a node's mere presence; the precondition fails loudly
 * if the layout stops discriminating.
 */
@RunWith(AndroidJUnit4::class)
class GroupAddMembersNarrowTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = AddMembersFixture.Calls()

    private fun row(aci: String) = compose.onNodeWithTag(AddMembersTags.row(aci))

    private fun top(aci: String): Dp = row(aci).getUnclippedBoundsInRoot().top

    private fun assertAtListTop(
        aci: String,
        why: String,
    ) {
        val list = compose.onNodeWithTag(AddMembersTags.LIST).getUnclippedBoundsInRoot()
        val rowTop = top(aci)
        assertTrue("$why: row $aci starts at ${rowTop.value}dp, the list at ${list.top.value}dp", near(rowTop, list.top))
    }

    @Test
    fun onA320x640dpScreenEachTabOpensAtItsTopAfterASelectionShrinksTheList() {
        compose.setContent {
            MsgrTheme {
                // requiredSize, anchored top-start: exactly CI's 320x640dp even on a shorter window (the 320x533dp
                // narrowPhoneApi35), which would otherwise clamp the height.
                Box(
                    modifier =
                    Modifier
                        .wrapContentSize(Alignment.TopStart, unbounded = true)
                        .requiredSize(NARROW_WIDTH, NARROW_HEIGHT),
                ) { AddMembersFixture.Content(calls) }
            }
        }
        val root = compose.onNodeWithTag(AddMembersTags.ROOT).getUnclippedBoundsInRoot()
        assertTrue(
            "screen $root is not ${NARROW_WIDTH.value}x${NARROW_HEIGHT.value}dp",
            near(root.right - root.left, NARROW_WIDTH) && near(root.bottom - root.top, NARROW_HEIGHT),
        )

        // Recent chats with Jonas selected: the chips row now takes list height, and Mara is still the first row.
        row(JONAS).performClick()
        compose.waitForIdle()
        assertAtListTop(MARA, "Recent chats scrolled before any tab switch")

        compose.onNodeWithTag(AddMembersTags.TAB_CONTACTS).performClick()
        compose.waitForIdle()

        // Precondition, loudly: the six contacts cannot all fit, so a list that kept Mara in place hides Amir. If the
        // layout ever grows enough to show them all, this test no longer discriminates and says so.
        val list = compose.onNodeWithTag(AddMembersTags.LIST).getUnclippedBoundsInRoot()
        val listHeight = list.bottom - list.top
        assertTrue(
            "the Contacts list is ${listHeight.value}dp tall: six ${MsgrDimens.addMembersRowHeight.value}dp rows fit",
            listHeight < MsgrDimens.addMembersRowHeight * CONTACTS,
        )

        // Green: Contacts opens at its top — Amir first, at the list's own top edge, Bea and Chen right below him.
        assertAtListTop(AMIR, "Contacts opened scrolled")
        val tops = listOf(AMIR, BEA, CHEN).map(::top)
        assertTrue("contacts top to bottom: $tops", tops == tops.sorted() && tops.distinct().size == tops.size)
        assertTrue(
            "Bea ${tops[1].value}dp is not one row below Amir ${tops[0].value}dp",
            (tops[1] - tops[0]) >= MsgrDimens.addMembersRowHeight - 0.5.dp,
        )

        // Scroll Contacts to its end, then back to Recent chats: Recent opens at its top too (Mara, then Dad).
        compose.onNodeWithTag(AddMembersTags.LIST).performScrollToNode(hasTestTag(AddMembersTags.row(PRIYA)))
        compose.waitForIdle()
        compose.onNodeWithTag(AddMembersTags.TAB_RECENT).performClick()
        compose.waitForIdle()
        assertAtListTop(MARA, "Recent chats reopened scrolled")
        assertTrue("Dad is not below Mara", top(DAD) > top(MARA))
    }

    private fun near(
        a: Dp,
        b: Dp,
    ): Boolean = (a - b).value in -1f..1f

    private companion object {
        /** CI's default emulator (reactivecircus/android-emulator-runner, no profile): 320x640 at 160dpi. */
        val NARROW_WIDTH = 320.dp
        val NARROW_HEIGHT = 640.dp

        /** Amir, Bea, Chen, Jonas, Mara and Priya: AddMembersFixture's discovered, unblocked contacts. */
        const val CONTACTS = 6
    }
}
