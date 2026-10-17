package app.msgr.android

import app.msgr.core.groups.GroupInfoRules
import app.msgr.core.groups.GroupInfoState
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupPermissions
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStateCipher
import app.msgr.core.groups.PermissionLevel

/**
 * The Group artboard's group, as test data (MSGR-6.2-ANDROID): "Tenants Union", 248 members, "Building updates and
 * meeting notes", a 4-week timer, admin approval on; this device ("You", Floor 3 rep) and Ines Vidal (Treasurer) are
 * the admins, everyone else a member. Built through :core's GroupInfoRules exactly as GroupInfoRoute builds it.
 */
object GroupFixture {
    const val GROUP_ID = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
    const val SELF = "0a000000-0000-4000-8000-00000000000a"
    const val INES = "0b000000-0000-4000-8000-00000000000b"
    const val MEMBERS = 248
    const val FOUR_WEEKS = 2_419_200

    /** The seeded record; [selfRole] and [permissions] vary it for the permission tests. */
    fun record(
        selfRole: GroupRole = GroupRole.Admin,
        permissions: GroupPermissions = GroupPermissions(),
    ): GroupRecord {
        val others = (1..MEMBERS - 2).map { GroupMember(memberAci(it), GroupRole.Member) }
        return GroupRecord(
            id = GROUP_ID,
            revision = 12,
            members = listOf(GroupMember(SELF, selfRole), GroupMember(INES, GroupRole.Admin)) + others,
            permissions = permissions,
            state = GroupState("Tenants Union", "Building updates and meeting notes", timerSeconds = FOUR_WEEKS),
            inviteLinkApproval = true,
            key = ByteArray(GroupStateCipher.KEY_BYTES),
        )
    }

    /** The screen state this device sees for [record]. */
    fun state(record: GroupRecord = record()): GroupInfoState = GroupInfoRules.state(
        record,
        SELF,
        nameOf = { aci -> if (aci == INES) "Ines Vidal" else "Neighbour ${aci.takeLast(3)}" },
        roleLineOf = { aci ->
            when (aci) {
                SELF -> "Floor 3 rep"
                INES -> "Treasurer"
                else -> null
            }
        },
    )

    /** Members only for sendMessages / editInfo: what a plain member sees under admin-only rules. */
    fun adminsOnly(): GroupPermissions = GroupPermissions(
        sendMessages = PermissionLevel.Admins,
        editInfo = PermissionLevel.Admins,
    )

    private fun memberAci(index: Int): String = "0c000000-0000-4000-8000-%012d".format(index)
}
