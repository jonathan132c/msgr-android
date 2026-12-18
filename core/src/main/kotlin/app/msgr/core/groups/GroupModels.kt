package app.msgr.core.groups

import java.util.UUID

/** A roster role, with MSGR-6.1-SERVER's wire names. [Pending] joined by link and waits for an admin's approval. */
enum class GroupRole(
    val wire: String,
) {
    Admin("admin"),
    Member("member"),
    Pending("pending"),
    ;

    /** True for a role that receives the group's messages (admin or member). */
    val isActive: Boolean get() = this != Pending

    /** Lookup from the wire / stored TEXT. */
    companion object {
        /** The role named [wire], or null for a name this build does not know. */
        fun fromWire(wire: String?): GroupRole? = entries.firstOrNull { it.wire == wire }
    }
}

/** Who a permission admits (MSGR-6.1-SERVER): only admins, or every non-pending member. */
enum class PermissionLevel(
    val wire: String,
) {
    Admins("admins"),
    Members("members"),
    ;

    /** Lookup from the wire / stored TEXT. */
    companion object {
        /** The level named [wire], or null for a name this build does not know. */
        fun fromWire(wire: String?): PermissionLevel? = entries.firstOrNull { it.wire == wire }
    }
}

/** The four permissions of a group, in the relay's wire order and the Group info screen's row order. */
enum class GroupPermission {
    EditInfo,
    AddMembers,
    SendMessages,
    PinMessages,
}

/**
 * A group's permissions record (MSGR-6.1-SERVER `{addMembers, sendMessages, editInfo, pinMessages}`). The defaults
 * are what a new group starts with — the Group artboard's values: editing info and pinning admins only, adding members
 * and sending open to every member.
 */
data class GroupPermissions(
    val addMembers: PermissionLevel = PermissionLevel.Members,
    val sendMessages: PermissionLevel = PermissionLevel.Members,
    val editInfo: PermissionLevel = PermissionLevel.Admins,
    val pinMessages: PermissionLevel = PermissionLevel.Admins,
) {
    /** The level [permission] is set to. */
    fun level(permission: GroupPermission): PermissionLevel = when (permission) {
        GroupPermission.EditInfo -> editInfo
        GroupPermission.AddMembers -> addMembers
        GroupPermission.SendMessages -> sendMessages
        GroupPermission.PinMessages -> pinMessages
    }

    /** These permissions with [permission] set to [level]. */
    fun with(
        permission: GroupPermission,
        level: PermissionLevel,
    ): GroupPermissions = when (permission) {
        GroupPermission.EditInfo -> copy(editInfo = level)
        GroupPermission.AddMembers -> copy(addMembers = level)
        GroupPermission.SendMessages -> copy(sendMessages = level)
        GroupPermission.PinMessages -> copy(pinMessages = level)
    }

    /** True when a caller with [role] (null: not on the roster) may do [permission] — the relay's own rule. */
    fun allows(
        permission: GroupPermission,
        role: GroupRole?,
    ): Boolean = when (role) {
        GroupRole.Admin -> true
        GroupRole.Member -> level(permission) == PermissionLevel.Members
        GroupRole.Pending, null -> false
    }
}

/** One roster row: an account and its role. */
data class GroupMember(
    val aci: String,
    val role: GroupRole,
)

/**
 * What the relay must never read about a group (MSGR-6.2-ANDROID; the same JSON iOS writes, docs/content-schema.md
 * "Group state"): name, description, avatar pointer and disappearing-message timer, encrypted into stateCiphertext
 * by [GroupStateCipher]. toString prints none of it.
 */
data class GroupState(
    val name: String,
    val description: String = "",
    val avatarAttachmentId: String? = null,
    /** The group's disappearing-message timer in seconds, 0 = off; the value lives here, not on the conversation. */
    val timerSeconds: Int = 0,
) {
    override fun toString(): String = "GroupState(timerSeconds=$timerSeconds)"
}

/** Where this device stands in a group, stored as groups.status. */
enum class GroupStatus(
    val sql: String,
) {
    /** On the roster as admin or member: sends and receives. */
    Active("active"),

    /** Joined by link with approval on: no composer, "Waiting for an admin to approve", send() is NotAllowed. */
    PendingApproval("pending"),

    /** Left, removed, or refused by the relay (403): the conversation stays, read-only. */
    Left("left"),
    ;

    /** Lookup from the stored TEXT. */
    companion object {
        /** The status stored as [sql]; an unknown value reads as [Left], which never sends. */
        fun fromSql(sql: String?): GroupStatus = entries.firstOrNull { it.sql == sql } ?: Left
    }
}

/**
 * Everything this device knows about one group (MSGR-6.2-ANDROID): the relay's roster, permissions and [revision];
 * the decrypted [state] (null until the group key arrived, e.g. right after a link join); the group [key]; this
 * device's sender-key [distributionId] and which members already hold that sender key ([senderKeySentTo]).
 *
 * Holds a key, so equality compares its bytes and toString prints the id only.
 */
data class GroupRecord(
    val id: String,
    val revision: Int,
    val members: List<GroupMember>,
    val permissions: GroupPermissions = GroupPermissions(),
    val state: GroupState? = null,
    val inviteLinkApproval: Boolean = false,
    /** MSGR-33.9-ANDROID: the relay's plaintext flag — members must block screenshots to open this group. */
    val blockScreenshotters: Boolean = false,
    val key: ByteArray? = null,
    val distributionId: UUID = GroupDistribution.initialId(id),
    val status: GroupStatus = GroupStatus.Active,
    /** ACIs that were sent this device's sender key for [distributionId]; cleared whenever it rotates. */
    val senderKeySentTo: Set<String> = emptySet(),
    /** The last invite link id this device minted (admins), shown as `<base>/g/<linkId>`. */
    val inviteLinkId: String? = null,
) {
    /** [aci]'s role, or null when it is not on the roster. */
    fun roleOf(aci: String): GroupRole? = members.firstOrNull { it.aci == aci }?.role

    /** Admins and members: who a group message goes to and who holds the group key. */
    val activeMembers: List<GroupMember> get() = members.filter { it.role.isActive }

    /** Link joins waiting for an admin. */
    val pendingMembers: List<GroupMember> get() = members.filter { it.role == GroupRole.Pending }

    /** The conversation title: the decrypted name, or [UNTITLED] until the key arrives. */
    val title: String get() = state?.name?.takeIf { it.isNotBlank() } ?: UNTITLED

    // detekt CyclomaticComplexMethod: one field-by-field comparison; the record has a key, so no generated equals.
    @Suppress("CyclomaticComplexMethod")
    override fun equals(other: Any?): Boolean = other is GroupRecord &&
        id == other.id &&
        revision == other.revision &&
        members == other.members &&
        permissions == other.permissions &&
        state == other.state &&
        inviteLinkApproval == other.inviteLinkApproval &&
        blockScreenshotters == other.blockScreenshotters &&
        (key?.let { k -> other.key?.contentEquals(k) == true } ?: (other.key == null)) &&
        distributionId == other.distributionId &&
        status == other.status &&
        senderKeySentTo == other.senderKeySentTo &&
        inviteLinkId == other.inviteLinkId

    override fun hashCode(): Int = id.hashCode() * HASH + revision

    override fun toString(): String = "GroupRecord(id=$id, revision=$revision, status=$status)"

    /** The placeholder title and the hash multiplier. */
    companion object {
        /** What a group is called before its state can be read. */
        const val UNTITLED = "Group"
        private const val HASH = 31
    }
}

/**
 * The sender-key distribution id rule both clients share (docs/content-schema.md "Group state"): a group starts with
 * distributionId = its group id (the relay mints a UUID), and every member removal moves the remover — and each
 * remaining member when it learns of the removal — to a fresh random UUID, so the removed member's sender keys stop
 * opening anything new. The id travels inside every SenderKeyDistributionMessage, so receivers never derive it.
 */
object GroupDistribution {
    /** The first distribution id of group [groupId]: the id itself when it is a UUID, else a name-based UUID of it. */
    fun initialId(groupId: String): UUID = try {
        UUID.fromString(groupId)
    } catch (_: IllegalArgumentException) {
        UUID.nameUUIDFromBytes(groupId.toByteArray(Charsets.UTF_8))
    }

    /** A fresh distribution id, after a member left or was removed. */
    fun rotated(): UUID = UUID.randomUUID()
}
