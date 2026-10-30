package app.msgr.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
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
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.GroupConversation
import app.msgr.android.ui.group.GroupInfoActions
import app.msgr.android.ui.group.GroupInfoScreen
import app.msgr.android.ui.group.GroupInfoTags
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.GroupComposerMode
import app.msgr.core.groups.GroupInfoState
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.GroupPermissions
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.MemberRowState
import app.msgr.core.groups.PermissionLevel
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Group info (MSGR-6.2-ANDROID AC4) rendered from the Group artboard's seeded group: its texts, chips, rows and member
 * markers, every row at least 44dp; plus the permission states (AC3) as the screens draw them. No DB, no network.
 */
@RunWith(AndroidJUnit4::class)
class GroupInfoScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = CopyOnWriteArrayList<String>()

    private val actions =
        object : GroupInfoActions {
            override fun onBack() {
                events += "back"
            }

            override fun onEdit() {
                events += "edit"
            }

            override fun onMentions() {
                events += "mentions"
            }

            override fun onSearch() {
                events += "search"
            }

            override fun onPermission(
                permission: GroupPermission,
                level: PermissionLevel,
            ) {
                events += "permission:$permission:$level"
            }

            override fun onApproval(on: Boolean) {
                events += "approval:$on"
            }

            override fun onCreateLink() {
                events += "create"
            }

            override fun onShareLink() {
                events += "share"
            }

            override fun onCopyLink() {
                events += "copy"
            }

            override fun onTimer() {
                events += "timer"
            }

            override fun onAddMembers() {
                events += "add-members"
            }

            override fun onMakeAdmin(aci: String) {
                events += "admin:$aci"
            }

            override fun onRemove(aci: String) {
                events += "remove:$aci"
            }

            override fun onApprove(aci: String) {
                events += "approve:$aci"
            }

            override fun onReject(aci: String) {
                events += "reject:$aci"
            }

            override fun onLeave() {
                events += "leave"
            }
        }

    private fun show(state: GroupInfoState = GroupFixture.state()) {
        compose.setContent { MsgrTheme { GroupInfoScreen(state, inviteUrl = null, actions = actions) } }
    }

    /** Scrolls the screen's list to the node matching [tag] (rows below the fold are not composed until then). */
    private fun scrollTo(tag: String) {
        compose.onNodeWithTag(GroupInfoTags.ROOT).performScrollToNode(hasTestTag(tag))
    }

    @Test
    fun theSeededGroupShowsEveryArtboardNodeAndEveryRowIsAtLeast44dp() {
        show()

        // The header is the list's first item: on a short screen it is disposed once the list scrolls further down,
        // so its 44dp floor is checked before any scroll.
        compose.onNodeWithTag(GroupInfoTags.BACK).assertHeightIsAtLeast(44.dp)
        compose.onNodeWithTag(GroupInfoTags.EDIT).assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("Tenants Union")).assertExists()
        compose.onNode(hasText("248 members · Building updates and meeting notes")).assertExists()
        listOf("Call", "Mentions", "Search", "Poll").forEach { compose.onNode(hasText(it)).assertExists() }
        val rows =
            listOf(
                "Edit group info",
                "Send messages",
                "Pin messages",
                "Invite link",
                "Disappearing messages",
            )
        rows.forEach {
            compose.onNodeWithTag(GroupInfoTags.ROOT).performScrollToNode(hasText(it))
            compose.onNode(hasText(it)).assertExists()
        }
        // "Add members" is also the Members header's button since MSGR-6.4-ANDROID: the permission row by its tag.
        val addMembersRow = GroupInfoTags.permission(GroupPermission.AddMembers.name)
        scrollTo(addMembersRow)
        compose.onNode(hasTestTag(addMembersRow) and hasText("Add members")).assertExists()
        scrollTo(GroupInfoTags.INVITE_LINK)
        compose.onNode(hasText("Admin approval on")).assertExists()
        scrollTo(GroupInfoTags.DISAPPEARING)
        compose.onNode(hasText("4 weeks")).assertExists()
        scrollTo(GroupInfoTags.member(GroupFixture.INES))
        compose.onNode(hasTestTag(GroupInfoTags.member(GroupFixture.INES)) and hasText("Admin")).assertExists()
        scrollTo(GroupInfoTags.member(GroupFixture.SELF))
        compose.onNode(hasTestTag(GroupInfoTags.member(GroupFixture.SELF)) and hasText("You")).assertExists()
        scrollTo(GroupInfoTags.LEAVE)
        compose.onNode(hasText("Leave group")).assertExists()

        val tags = GroupInfoTags.ROWS + GroupInfoTags.member(GroupFixture.SELF) + GroupInfoTags.member(GroupFixture.INES)
        tags.forEach { tag ->
            scrollTo(tag)
            compose.onNodeWithTag(tag).assertHeightIsAtLeast(44.dp)
        }
    }

    /** MSGR-6.4-ANDROID AC1: addMembers = members shows "Add members" (a real 44dp target) and a tap reports it. */
    @Test
    fun addMembersMembersShowsTheAddMembersButtonAtLeast44dpToAMember() {
        val permissions = GroupPermissions(addMembers = PermissionLevel.Members)
        show(GroupFixture.state(GroupFixture.record(GroupRole.Member, permissions)))

        scrollTo(GroupInfoTags.ADD_MEMBERS)
        val button = compose.onNodeWithTag(GroupInfoTags.ADD_MEMBERS)
        button.assertIsDisplayed().assertIsEnabled()
        compose.onNode(hasTestTag(GroupInfoTags.ADD_MEMBERS) and hasText("Add members")).assertExists()
        val bounds = button.getUnclippedBoundsInRoot()
        assertTrue("the button is ${bounds.height} tall", bounds.height >= 44.dp)
        assertTrue("the button is ${bounds.width} wide", bounds.width >= 44.dp)
        button.performClick()
        compose.waitForIdle()

        assertEquals("events", listOf("add-members"), events.toList())
    }

    /** MSGR-6.4-ANDROID AC1: addMembers = admins and the caller is a member: no "Add members" button at all. */
    @Test
    fun addMembersAdminsHidesTheButtonFromAMemberButShowsItToAnAdmin() {
        val permissions = GroupPermissions(addMembers = PermissionLevel.Admins)
        show(GroupFixture.state(GroupFixture.record(GroupRole.Member, permissions)))

        // The Members header item sits right above the first member rows: scrolled there, it is composed.
        scrollTo(GroupInfoTags.member(GroupFixture.SELF))
        compose.onNodeWithTag(GroupInfoTags.member(GroupFixture.SELF)).assertIsDisplayed()
        compose.onNodeWithTag(GroupInfoTags.ADD_MEMBERS).assertDoesNotExist()
    }

    @Test
    fun anAdminUnderAddMembersAdminsSeesTheButton() {
        val permissions = GroupPermissions(addMembers = PermissionLevel.Admins)
        show(GroupFixture.state(GroupFixture.record(GroupRole.Admin, permissions)))

        scrollTo(GroupInfoTags.ADD_MEMBERS)
        compose.onNodeWithTag(GroupInfoTags.ADD_MEMBERS).assertExists().assertHeightIsAtLeast(44.dp)
    }

    @Test
    fun aMemberUnderEditInfoAdminsSeesEditAndEveryChooserDisabledAndAnAdminEnabled() {
        show(GroupFixture.state(GroupFixture.record(GroupRole.Member, GroupFixture.adminsOnly())))

        compose.onNodeWithTag(GroupInfoTags.EDIT).assertIsNotEnabled()
        GroupPermission.entries.forEach { compose.onNodeWithTag(GroupInfoTags.permission(it.name)).assertIsNotEnabled() }
    }

    @Test
    fun anAdminSeesEditAndTheChoosersEnabledAndAPickIsReported() {
        show(GroupFixture.state(GroupFixture.record(GroupRole.Admin, GroupFixture.adminsOnly())))

        compose.onNodeWithTag(GroupInfoTags.EDIT).assertIsEnabled()
        GroupPermission.entries.forEach { compose.onNodeWithTag(GroupInfoTags.permission(it.name)).assertIsEnabled() }
        compose.onNodeWithTag(GroupInfoTags.permission(GroupPermission.PinMessages.name)).performClick()
        compose.onNode(hasText("All members") and hasAnyAncestor(hasTestTag(GroupInfoTags.CHOOSER))).performClick()
        compose.waitForIdle()

        assertEquals("events", listOf("permission:PinMessages:Members"), events.toList())
    }

    @Test
    fun aMemberUnderSendMessagesAdminsSeesOnlyAdminsCanSendMessagesInsteadOfTheComposer() {
        showConversation(GroupComposerMode.AdminsOnly)

        compose.onNodeWithTag(ConversationTags.GROUP_NOTICE).assertExists()
        compose.onNode(hasText("Only admins can send messages")).assertExists()
    }

    @Test
    fun aPendingJoinSeesWaitingForAnAdminToApprove() {
        showConversation(GroupComposerMode.PendingApproval)

        compose.onNode(hasText("Waiting for an admin to approve")).assertExists()
    }

    @Test
    fun aBareAtInAFortyMemberGroupKeepsTheComposerOnScreenAndThePickerWithinItsCap() {
        val members =
            (1..40).map { n ->
                val aci = "0f000000-0000-4000-8000-" + n.toString().padStart(12, '0')
                MemberRowState(aci, "Member $n", "M$n", null, admin = false, self = false, manageable = false)
            }

        showConversation(GroupComposerMode.Open, members, ComposerState(text = "@"))

        val picker = compose.onNodeWithTag(ConversationTags.MENTION_PICKER).getUnclippedBoundsInRoot().height
        assertTrue("the picker is $picker tall", picker <= MsgrDimens.mentionPickerMaxHeight)
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertIsDisplayed()
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertHeightIsAtLeast(44.dp)
        compose.onNodeWithTag(ConversationTags.MENTION_PICKER).performScrollToNode(hasText("Member 40"))
        compose.onNode(hasText("Member 40")).assertIsDisplayed()
    }

    private fun showConversation(
        mode: GroupComposerMode,
        members: List<MemberRowState> = emptyList(),
        composer: ComposerState = ComposerState(),
    ) {
        val state =
            ConversationUiState(
                title = "Tenants Union",
                selfAci = GroupFixture.SELF,
                group = GroupConversation(mode, members),
            )
        val conversationActions =
            object : ConversationActions {
                override fun onBack() = Unit

                override fun onComposerChange(text: String) = Unit

                override fun onSend() = Unit

                override fun onReply(message: MessageRow) = Unit

                override fun onCancelReply() = Unit

                override fun onRetry(message: MessageRow) = Unit
            }
        compose.setContent {
            MsgrTheme { ConversationScreen(state, composer, conversationActions, ConversationFormat(ZoneOffset.UTC)) }
        }
    }
}
