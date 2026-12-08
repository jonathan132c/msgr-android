package app.msgr.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.group.DisbandError
import app.msgr.android.ui.group.DisbandUi
import app.msgr.android.ui.group.GroupInfoActions
import app.msgr.android.ui.group.GroupInfoScreen
import app.msgr.android.ui.group.GroupInfoTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.groups.GroupInfoState
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.PermissionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-33.3-ANDROID AC1/AC2/AC4 on the Group info screen over the Group artboard's group ([GroupFixture]): an admin
 * has the destructive "Disband group" row below "Leave group" (a measured ≥44dp target), a plain member has none; its
 * dialog carries the exact title, warning and buttons; "Cancel" closes it and asks for nothing — the recording
 * actions are the screen's only way to the network, and they record no disband; "Disband" asks exactly once, and
 * the running call shows progress; each failure shows its own exact message.
 */
@RunWith(AndroidJUnit4::class)
class GroupDisbandScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = CopyOnWriteArrayList<String>()

    private val actions =
        object : GroupInfoActions {
            override fun onBack() = record("back")

            override fun onEdit() = record("edit")

            override fun onMentions() = record("mentions")

            override fun onSearch() = record("search")

            override fun onPermission(
                permission: GroupPermission,
                level: PermissionLevel,
            ) = record("permission")

            override fun onApproval(on: Boolean) = record("approval")

            override fun onCreateLink() = record("create")

            override fun onShareLink() = record("share")

            override fun onCopyLink() = record("copy")

            override fun onTimer() = record("timer")

            override fun onAddMembers() = record("add-members")

            override fun onMakeAdmin(aci: String) = record("admin")

            override fun onRemove(aci: String) = record("remove")

            override fun onApprove(aci: String) = record("approve")

            override fun onReject(aci: String) = record("reject")

            override fun onLeave() = record("leave")

            override fun onDisband() = record("disband")

            override fun onDisbandErrorClosed() = record("disband-error-closed")
        }

    private fun record(event: String) {
        events += event
    }

    private fun show(
        state: GroupInfoState = GroupFixture.state(),
        disband: DisbandUi = DisbandUi(),
    ) {
        compose.setContent {
            MsgrTheme { GroupInfoScreen(state, inviteUrl = null, actions = actions, disband = disband) }
        }
    }

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag(GroupInfoTags.ROOT).performScrollToNode(hasTestTag(tag))
    }

    private fun openDialog() {
        scrollTo(GroupInfoTags.DISBAND)
        compose.onNodeWithTag(GroupInfoTags.DISBAND).performClick()
        compose.waitForIdle()
    }

    @Test
    fun anAdminHasTheDisbandRowBelowLeaveGroupAtLeast44dp() {
        show()

        scrollTo(GroupInfoTags.DISBAND)
        val row = compose.onNodeWithTag(GroupInfoTags.DISBAND)
        row.assertIsDisplayed()
        compose.onNode(hasTestTag(GroupInfoTags.DISBAND) and hasText("Disband group")).assertExists()
        val bounds = row.getUnclippedBoundsInRoot()
        assertTrue("the row is ${bounds.height} tall", bounds.height >= 44.dp)
        assertTrue("the row is ${bounds.width} wide", bounds.width >= 44.dp)
        val leave = compose.onNodeWithTag(GroupInfoTags.LEAVE).getUnclippedBoundsInRoot()
        assertTrue("Disband (${bounds.top}) sits below Leave (${leave.bottom})", bounds.top >= leave.bottom)
    }

    @Test
    fun aPlainMemberHasNoDisbandRow() {
        show(GroupFixture.state(GroupFixture.record(GroupRole.Member)))

        scrollTo(GroupInfoTags.LEAVE)
        compose.onNodeWithTag(GroupInfoTags.LEAVE).assertIsDisplayed()
        compose.onNodeWithTag(GroupInfoTags.DISBAND).assertDoesNotExist()
        compose.onNode(hasText("Disband group")).assertDoesNotExist()
    }

    @Test
    fun theDialogCarriesTheExactTextsAndCancelAsksForNothing() {
        show()

        openDialog()

        compose.onNode(hasText("Disband Tenants Union?")).assertIsDisplayed()
        compose.onNode(hasText(WARNING)).assertIsDisplayed()
        compose.onNode(hasTestTag(GroupInfoTags.DISBAND_CANCEL) and hasText("Cancel")).assertIsDisplayed()
        compose.onNode(hasTestTag(GroupInfoTags.DISBAND_CONFIRM) and hasText("Disband")).assertIsDisplayed()
        assertEquals("events before a choice", emptyList<String>(), events.toList())

        compose.onNodeWithTag(GroupInfoTags.DISBAND_CANCEL).performClick()
        compose.waitForIdle()

        compose.onNode(hasText("Disband Tenants Union?")).assertDoesNotExist()
        assertEquals("events after Cancel", emptyList<String>(), events.toList())
        compose.onNodeWithTag(GroupInfoTags.DISBAND).assertIsDisplayed()
    }

    @Test
    fun disbandAsksExactlyOnce() {
        show()

        openDialog()
        compose.onNodeWithTag(GroupInfoTags.DISBAND_CONFIRM).performClick()
        compose.waitForIdle()

        assertEquals("events after Disband", listOf("disband"), events.toList())
    }

    @Test
    fun aRunningDisbandShowsProgressWithCancelDisabled() {
        show(disband = DisbandUi(busy = true))

        compose.onNodeWithTag(GroupInfoTags.DISBAND_PROGRESS).assertIsDisplayed()
        compose.onNodeWithTag(GroupInfoTags.DISBAND_CONFIRM).assertDoesNotExist()
        compose.onNodeWithTag(GroupInfoTags.DISBAND_CANCEL).assertIsNotEnabled()
        compose.onNode(hasText("Disband Tenants Union?")).assertIsDisplayed()
    }

    @Test
    fun a403ShowsTheAdminsOnlyMessage() {
        show(disband = DisbandUi(error = DisbandError.Forbidden))

        val message = hasTestTag(GroupInfoTags.DISBAND_ERROR) and hasText("Only admins can disband this group")
        compose.onNode(message).assertIsDisplayed()
        compose.onNode(hasText("Close")).performClick()
        compose.waitForIdle()

        assertEquals("events", listOf("disband-error-closed"), events.toList())
    }

    @Test
    fun aNetworkFailureShowsTheTryAgainMessage() {
        show(disband = DisbandUi(error = DisbandError.Failed))

        val message = hasTestTag(GroupInfoTags.DISBAND_ERROR) and hasText("Couldn't disband the group. Try again.")
        compose.onNode(message).assertIsDisplayed()
        compose.onNode(hasText("Only admins can disband this group")).assertDoesNotExist()
    }

    private companion object {
        const val WARNING =
            "This deletes the group and all of its messages and media from every member's devices. " +
                "This can't be undone."
    }
}
