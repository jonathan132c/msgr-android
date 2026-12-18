package app.msgr.core.groups

import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.SendResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.2-ANDROID AC3, the Group info view-model state ([GroupInfoRules]): with editInfo = admins a member sees "Edit"
 * and every Permissions chooser disabled and an admin sees them enabled; with sendMessages = admins a member's composer
 * is replaced ("Only admins can send messages"). Plus the action guards behind the same rules.
 */
class GroupPermissionsStateTest {
    private fun record(permissions: GroupPermissions): GroupRecord = GroupRecord(
        id = GROUP,
        revision = 3,
        members = listOf(GroupMember(ADMIN, GroupRole.Admin), GroupMember(MEMBER, GroupRole.Member)),
        permissions = permissions,
        state = GroupState("Tenants Union", "Building updates and meeting notes", timerSeconds = 2_419_200),
        key = ByteArray(GroupStateCipher.KEY_BYTES),
    )

    @Test
    fun `editInfo admins - a member sees Edit and every chooser disabled, an admin sees them enabled`() {
        val group = record(GroupPermissions(editInfo = PermissionLevel.Admins))

        val member = GroupInfoRules.state(group, MEMBER)
        val admin = GroupInfoRules.state(group, ADMIN)

        assertFalse(member.editEnabled, "a member's Edit")
        assertTrue(member.permissions.none { it.enabled }, "a member's choosers: ${member.permissions}")
        assertFalse(member.timerEnabled, "a member's timer row")
        assertFalse(member.manageInviteLink, "a member's invite link controls")
        assertTrue(admin.editEnabled, "an admin's Edit")
        assertTrue(admin.permissions.all { it.enabled }, "an admin's choosers: ${admin.permissions}")
        assertTrue(admin.manageInviteLink, "an admin's invite link controls")
    }

    @Test
    fun `editInfo members - a member's Edit is enabled but the choosers stay admins-only`() {
        val member = GroupInfoRules.state(record(GroupPermissions(editInfo = PermissionLevel.Members)), MEMBER)

        assertTrue(member.editEnabled, "a member's Edit")
        assertTrue(member.permissions.none { it.enabled }, "a member's choosers: ${member.permissions}")
    }

    @Test
    fun `sendMessages admins - a member's composer is AdminsOnly and an admin's is open`() {
        val group = record(GroupPermissions(sendMessages = PermissionLevel.Admins))

        assertEquals(GroupComposerMode.AdminsOnly, GroupInfoRules.state(group, MEMBER).composer, "member")
        assertEquals(GroupComposerMode.Open, GroupInfoRules.state(group, ADMIN).composer, "admin")
        val open = record(GroupPermissions(sendMessages = PermissionLevel.Members))
        assertEquals(GroupComposerMode.Open, GroupInfoRules.composerMode(open, MEMBER), "sendMessages members")
    }

    @Test
    fun `the state carries the artboard's rows in order, members You first, and requests for admins only`() {
        val group =
            record(GroupPermissions()).copy(
                members =
                listOf(
                    GroupMember(MEMBER, GroupRole.Member),
                    GroupMember(ADMIN, GroupRole.Admin),
                    GroupMember(PENDING, GroupRole.Pending),
                ),
            )
        val names = mapOf(MEMBER to "Ines Vidal")

        val admin = GroupInfoRules.state(group, ADMIN, names::get) { if (it == ADMIN) "Floor 3 rep" else null }
        val member = GroupInfoRules.state(group, MEMBER, names::get)

        assertEquals("TU", admin.initials, "avatar initials")
        assertEquals(2, admin.memberCount, "active members")
        assertEquals("Building updates and meeting notes", admin.description, "description")
        assertEquals(GroupInfoRules.PERMISSION_ORDER, admin.permissions.map { it.permission }, "row order")
        assertEquals(
            listOf(PermissionLevel.Admins, PermissionLevel.Members, PermissionLevel.Members, PermissionLevel.Admins),
            admin.permissions.map { it.level },
            "the artboard's default levels",
        )
        assertEquals(listOf("You", "Ines Vidal"), admin.members.map { it.name }, "member order")
        assertEquals("Floor 3 rep", admin.members.first().roleLine, "role line")
        assertTrue(admin.members.first().self && admin.members.first().admin, "the You row")
        assertEquals(listOf(false, true), admin.members.map { it.manageable }, "long-press for admins on others")
        assertEquals(listOf(PENDING), admin.pendingRequests.map { it.aci }, "an admin's requests")
        assertTrue(member.pendingRequests.isEmpty(), "a member sees requests")
        assertTrue(member.members.none { it.manageable }, "a member can manage rows")
        assertEquals(2_419_200, admin.timerSeconds, "the timer comes from the group state")
    }

    /**
     * MSGR-6.4-ANDROID AC1: Group info's "Add members" button follows addMembers exactly as GroupManager.addMembers
     * does — members: a member and an admin see it; admins: only an admin; a group this device left or is waiting to
     * join: nobody.
     */
    @Test
    fun `canAddMembers follows addMembers and the caller's role, and is false outside an active group`() {
        val members = record(GroupPermissions(addMembers = PermissionLevel.Members))
        val admins = record(GroupPermissions(addMembers = PermissionLevel.Admins))

        assertTrue(GroupInfoRules.state(members, MEMBER).canAddMembers, "addMembers members, a member")
        assertTrue(GroupInfoRules.state(members, ADMIN).canAddMembers, "addMembers members, an admin")
        assertFalse(GroupInfoRules.state(admins, MEMBER).canAddMembers, "addMembers admins, a member")
        assertTrue(GroupInfoRules.state(admins, ADMIN).canAddMembers, "addMembers admins, an admin")
        val left = members.copy(status = GroupStatus.Left)
        val pending = members.copy(status = GroupStatus.PendingApproval)
        assertFalse(GroupInfoRules.state(left, ADMIN).canAddMembers, "a group this device left")
        assertFalse(GroupInfoRules.state(pending, MEMBER).canAddMembers, "a join waiting for approval")
    }

    /**
     * MSGR-33.3-ANDROID AC1: "Disband group" shows to an admin of an active group only — never to a member, even one
     * who may leave (so the row is not gated on canLeave), nor to a pending join or a group this device left.
     */
    @Test
    fun `canDisband is true only for an admin of an active group`() {
        val group = record(GroupPermissions()).copy(members = record(GroupPermissions()).members + PENDING_MEMBER)

        val admin = GroupInfoRules.state(group, ADMIN)
        val member = GroupInfoRules.state(group, MEMBER)

        assertTrue(admin.canDisband, "an admin of an active group")
        assertFalse(member.canDisband, "a member (who can leave: ${member.canLeave})")
        assertTrue(member.canLeave, "the member case must be one that may leave")
        val pending = group.copy(status = GroupStatus.PendingApproval)
        assertFalse(GroupInfoRules.state(pending, PENDING).canDisband, "a join waiting for approval")
        val left = group.copy(status = GroupStatus.Left)
        assertFalse(GroupInfoRules.state(left, ADMIN).canDisband, "an admin of a group this device left")
    }

    /**
     * MSGR-33.9-ANDROID AC3: the screenshot switch is enabled for an admin of an active group only — editInfo open to
     * members does not enable it for a member (the relay's PATCH rule), and the flag shows through either way.
     */
    @Test
    fun `canChangeScreenshots is true only for an admin of an active group, whatever editInfo says`() {
        val open = record(GroupPermissions().with(GroupPermission.EditInfo, PermissionLevel.Members))
        val group = open.copy(blockScreenshotters = true)

        val admin = GroupInfoRules.state(group, ADMIN)
        val member = GroupInfoRules.state(group, MEMBER)

        assertTrue(admin.canChangeScreenshots, "an admin of an active group")
        assertFalse(member.canChangeScreenshots, "a member with editInfo open to members (edit ${member.editEnabled})")
        assertTrue(member.editEnabled, "the member case must be one editInfo admits")
        assertTrue(member.blockScreenshotters && admin.blockScreenshotters, "the flag shows for both")
        val left = group.copy(status = GroupStatus.Left)
        assertFalse(GroupInfoRules.state(left, ADMIN).canChangeScreenshots, "an admin of a group this device left")
        assertFalse(GroupInfoRules.state(open, ADMIN).blockScreenshotters, "the default flag")
    }

    @Test
    fun `a member's admin-only actions are refused with no request, and the timer write goes into the group state`() {
        val transport = RecordingTransport(FakeGroupServer.ok("""{"revision":4}"""))
        val messages = InMemoryMessageStore()
        val store = InMemoryGroupStore(messages)
        val client = GroupClient(transport)
        val sends = mutableListOf<String>()
        val oneToOne = app.msgr.core.messaging.ContentSender { peer, _, _ -> SendResult.Sent.also { sends += peer } }
        val sender =
            GroupSender(NoProtocol.store, store, client, oneToOne, MEMBER, ownSessions = NoProtocol.ownSessions)
        val manager = GroupManager(store, messages, client, sender, oneToOne, MEMBER, { 1L })
        store.putGroup(record(GroupPermissions(editInfo = PermissionLevel.Members)))

        val refused =
            listOf(
                manager.setPermission(GROUP, GroupPermission.PinMessages, PermissionLevel.Members),
                manager.setInviteLinkApproval(GROUP, true),
                manager.makeAdmin(GROUP, MEMBER),
                manager.remove(GROUP, ADMIN),
                manager.createInviteLink(GROUP),
                manager.approve(GROUP, PENDING),
            )
        assertTrue(refused.all { it == GroupFailure.NotAllowed }, "a member's admin actions: $refused")
        assertEquals(0, transport.requests.size, "requests: ${transport.requests}")

        val timer = manager.setTimer(GROUP, 604_800)

        assertEquals(GroupOutcome.Patched(4), timer, "the timer change")
        val patch = GroupsJson.decodeFromString<PatchGroupRequest>(checkNotNull(transport.requests.single().jsonBody))
        assertEquals(3, patch.revision, "the revision the change carried")
        assertTrue(patch.stateCiphertext != null && patch.members == null, "the timer travels in the sealed state")
        val stored = checkNotNull(store.group(GROUP))
        assertEquals(604_800, stored.state?.timerSeconds, "the group state's timer")
        assertEquals(4, stored.revision, "the revision on record")
        assertEquals(604_800, messages.conversation(GROUP)?.expireTimerSeconds, "the conversation timer")
        assertTrue(sends.isEmpty(), "a state change sent 1:1 messages: $sends")
    }

    private companion object {
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val ADMIN = "0a000000-0000-4000-8000-00000000000a"
        const val MEMBER = "0b000000-0000-4000-8000-00000000000b"
        const val PENDING = "0e000000-0000-4000-8000-00000000000e"
        val PENDING_MEMBER = GroupMember(PENDING, GroupRole.Pending)
    }
}
