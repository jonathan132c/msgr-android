package app.msgr.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.group.GroupInfoActions
import app.msgr.android.ui.group.GroupInfoScreen
import app.msgr.android.ui.group.GroupInfoTags
import app.msgr.android.ui.group.GroupScreenshotUi
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.groups.GroupInfoState
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.PermissionLevel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-33.9-ANDROID AC3 (stateless half): the group's "Require screenshot blocking" switch on Group info. A member sees
 * it DISABLED with "Only admins can change this" and a tap reaches no action; an admin sees it enabled, at least 44dp
 * tall, and a tap emits the one action with the new value. After a relay 403 the screen says the same words under the
 * switch's refused tag, which a member's static reason does not carry.
 */
@RunWith(AndroidJUnit4::class)
class GroupScreenshotSwitchTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = CopyOnWriteArrayList<String>()

    private val actions =
        object : GroupInfoActions {
            override fun onBack() = Unit

            override fun onEdit() = Unit

            override fun onMentions() = Unit

            override fun onSearch() = Unit

            override fun onPermission(
                permission: GroupPermission,
                level: PermissionLevel,
            ) = Unit

            override fun onApproval(on: Boolean) = Unit

            override fun onBlockScreenshotters(on: Boolean) {
                events += "screenshots:$on"
            }

            override fun onCreateLink() = Unit

            override fun onShareLink() = Unit

            override fun onCopyLink() = Unit

            override fun onTimer() = Unit

            override fun onAddMembers() = Unit

            override fun onMakeAdmin(aci: String) = Unit

            override fun onRemove(aci: String) = Unit

            override fun onApprove(aci: String) = Unit

            override fun onReject(aci: String) = Unit

            override fun onLeave() = Unit
        }

    private fun show(
        state: GroupInfoState,
        ui: GroupScreenshotUi = GroupScreenshotUi(),
    ) {
        compose.setContent {
            MsgrTheme { GroupInfoScreen(state, inviteUrl = null, actions = actions, screenshots = ui) }
        }
        compose.onNodeWithTag(GroupInfoTags.ROOT).performScrollToNode(hasTestTag(GroupInfoTags.SCREENSHOTS))
    }

    @Test
    fun aMemberSeesTheSwitchDisabledWithTheReasonAndATapDoesNothing() {
        show(GroupFixture.state(GroupFixture.record(GroupRole.Member)))

        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).assertIsNotEnabled()
        // The toggleable row merges its caption, so the caption's own tag is only in the unmerged tree.
        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS_ADMINS_ONLY, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).performClick()
        compose.waitForIdle()

        assertEquals("a disabled switch emitted ${events.toList()}", emptyList<String>(), events.toList())
    }

    @Test
    fun anAdminSeesItEnabledAtLeast44dpAndATapEmitsTheNewValue() {
        show(GroupFixture.state(GroupFixture.record(GroupRole.Admin)))

        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).assertIsEnabled().assertHeightIsAtLeast(44.dp)
        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).performClick()
        compose.waitForIdle()

        assertEquals("events", listOf("screenshots:true"), events.toList())
    }

    @Test
    fun theSwitchShowsTheValueTheRouteHoldsWhileItsRequestIsInFlight() {
        show(GroupFixture.state(GroupFixture.record(GroupRole.Admin)), GroupScreenshotUi(on = true))

        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).performClick()
        compose.waitForIdle()

        // On (the pending pick) toggles to off.
        assertEquals("events", listOf("screenshots:false"), events.toList())
    }

    @Test
    fun aRefusedChangeSaysSoUnderItsOwnTag() {
        show(GroupFixture.state(GroupFixture.record(GroupRole.Admin)), GroupScreenshotUi(refused = true))

        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS_REFUSED, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).assertIsEnabled()
    }
}
