package app.msgr.core.groups

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow

/**
 * What a group conversation's composer is (MSGR-6.2-ANDROID): [Open], or replaced by a line — [AdminsOnly] ("Only
 * admins can send messages", sendMessages = admins and this account is a member), [PendingApproval] ("Waiting for an
 * admin to approve") or [Left].
 */
enum class GroupComposerMode {
    Open,
    AdminsOnly,
    PendingApproval,
    Left,
}

/** One Permissions row: its [level] ("Admins only" / "All members"), and whether its chooser opens ([enabled]). */
data class PermissionRowState(
    val permission: GroupPermission,
    val level: PermissionLevel,
    val enabled: Boolean,
)

/**
 * One Members row: initials, display name, role line, the Admin badge, the You marker, and whether a long press
 * offers Make admin / Remove ([manageable]: the caller is an admin and the row is someone else).
 */
data class MemberRowState(
    val aci: String,
    val name: String,
    val initials: String,
    val roleLine: String?,
    val admin: Boolean,
    val self: Boolean,
    val manageable: Boolean,
)

/**
 * The Group info screen as data (MSGR-6.2-ANDROID; the Group artboard), built by [GroupInfoRules.state] in :core so
 * every permission rule is JVM-tested and the Compose screen only renders it. Strings that need a locale ("members",
 * "Admins only") are :app resources; this carries the facts they are built from.
 */
data class GroupInfoState(
    val groupId: String,
    val title: String,
    val initials: String,
    val memberCount: Int,
    val description: String,
    /** "Edit" is enabled only when editInfo admits the caller's role. */
    val editEnabled: Boolean,
    /** The four rows in the artboard's order: Edit group info, Add members, Send messages, Pin messages. */
    val permissions: List<PermissionRowState>,
    val inviteLinkApproval: Boolean,
    /** Admins toggle approval, create, share and copy the link; members see the row read-only. */
    val manageInviteLink: Boolean,
    val inviteLinkId: String?,
    val timerSeconds: Int,
    /** The timer row opens the picker only when editInfo admits the caller (the value lives in the group state). */
    val timerEnabled: Boolean,
    /** This account first, then admins, then members, each by name. */
    val members: List<MemberRowState>,
    /** Pending link joins; shown to admins only, as the "<N> requests" row on top of the members list. */
    val pendingRequests: List<MemberRowState>,
    val canLeave: Boolean,
    val composer: GroupComposerMode,
    /**
     * The Members header's "Add members" button shows only when the group is active and its addMembers permission
     * admits the caller's role (MSGR-6.4-ANDROID) — the same rule GroupManager.addMembers checks before any request.
     */
    val canAddMembers: Boolean = false,
    /**
     * The destructive "Disband group" row below "Leave group" shows only to an admin of an active group
     * (MSGR-33.3-ANDROID) — the same rule [GroupDisband.disband] checks before DELETE /groups/{id}.
     */
    val canDisband: Boolean = false,
    /** MSGR-33.9-ANDROID: the group requires members to block screenshots (the relay's plaintext flag). */
    val blockScreenshotters: Boolean = false,
    /**
     * The Permissions section's screenshot switch is enabled only for an admin of an active group — editInfo does not
     * matter, like the relay's PATCH rule. A member sees it disabled with "Only admins can change this".
     */
    val canChangeScreenshots: Boolean = false,
)

/** The Group info screen's rules (MSGR-6.2-ANDROID), pure so the permission matrix is unit-tested. */
object GroupInfoRules {
    /** The four permission rows, in the artboard's order. */
    val PERMISSION_ORDER: List<GroupPermission> =
        listOf(
            GroupPermission.EditInfo,
            GroupPermission.AddMembers,
            GroupPermission.SendMessages,
            GroupPermission.PinMessages,
        )

    /**
     * [record] as [selfAci] sees it. [nameOf] names a member (a contact title), null when unknown — the row then shows
     * the aci; [roleLineOf] gives the line under the name (null: none).
     */
    fun state(
        record: GroupRecord,
        selfAci: String,
        nameOf: (aci: String) -> String? = { null },
        roleLineOf: (aci: String) -> String? = { null },
    ): GroupInfoState {
        val role = record.roleOf(selfAci)
        val active = record.status == GroupStatus.Active
        val admin = active && role == GroupRole.Admin
        val editInfo = active && record.permissions.allows(GroupPermission.EditInfo, role)
        val row = { member: GroupMember ->
            val self = member.aci == selfAci
            val name = if (self) YOU else nameOf(member.aci) ?: member.aci
            MemberRowState(
                aci = member.aci,
                name = name,
                initials = if (self) YOU else ChatListFormat.initials(name),
                roleLine = roleLineOf(member.aci),
                admin = member.role == GroupRole.Admin,
                self = self,
                manageable = admin && !self,
            )
        }
        val members =
            record.activeMembers
                .map(row)
                .sortedWith(compareBy<MemberRowState>({ !it.self }, { !it.admin }, { it.name.lowercase() }))
        return GroupInfoState(
            groupId = record.id,
            title = record.title,
            initials = ChatListFormat.initials(record.title),
            memberCount = record.activeMembers.size,
            description = record.state?.description.orEmpty(),
            editEnabled = editInfo,
            permissions = PERMISSION_ORDER.map { PermissionRowState(it, record.permissions.level(it), admin) },
            inviteLinkApproval = record.inviteLinkApproval,
            manageInviteLink = admin,
            inviteLinkId = record.inviteLinkId,
            timerSeconds = record.state?.timerSeconds ?: 0,
            timerEnabled = editInfo,
            members = members,
            pendingRequests = if (admin) record.pendingMembers.map(row) else emptyList(),
            canLeave = active,
            composer = composerMode(record, selfAci),
            canAddMembers = active && record.permissions.allows(GroupPermission.AddMembers, role),
            canDisband = admin,
            blockScreenshotters = record.blockScreenshotters,
            canChangeScreenshots = admin,
        )
    }

    /** What the group conversation's composer is for [selfAci]. */
    fun composerMode(
        record: GroupRecord,
        selfAci: String,
    ): GroupComposerMode = when (record.status) {
        GroupStatus.PendingApproval -> GroupComposerMode.PendingApproval
        GroupStatus.Left -> GroupComposerMode.Left
        GroupStatus.Active ->
            if (record.permissions.allows(GroupPermission.SendMessages, record.roleOf(selfAci))) {
                GroupComposerMode.Open
            } else {
                GroupComposerMode.AdminsOnly
            }
    }

    /** What this account is called in its own member row and avatar (the artboard's "You"). */
    const val YOU = "You"
}

/**
 * The Mentions and Search chips' local filters (MSGR-6.2-ANDROID): both read this device's stored messages only — no
 * request ever leaves the device for either.
 */
object GroupMessageFilters {
    /**
     * Messages from others in [messages] that mention this account: a body carrying `@<name>` for one of [selfNames]
     * (the names others know this account by — its profile name, its username), case-insensitively.
     */
    fun mentioning(
        messages: List<MessageRow>,
        selfAci: String,
        selfNames: Collection<String>,
    ): List<MessageRow> {
        val tokens = selfNames.filter { it.isNotBlank() }.map { "@${it.trim()}" }
        return messages.filter { row ->
            val body = row.body.orEmpty()
            val fromOthers = row.senderAci != selfAci && row.kind == MessageKind.Text
            fromOthers && tokens.any { body.contains(it, ignoreCase = true) }
        }
    }

    /** Text messages in [messages] whose body contains [query], case-insensitively; none for a blank query. */
    fun search(
        messages: List<MessageRow>,
        query: String,
    ): List<MessageRow> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return messages.filter { it.kind == MessageKind.Text && it.body.orEmpty().contains(needle, ignoreCase = true) }
    }

    /** The `@query` being typed at the end of [text] (a mention in progress), or null when there is none. */
    fun mentionQuery(text: String): String? = MENTION_AT_END.find(text)?.groupValues?.get(1)

    /** [text] with its trailing `@query` replaced by `@[name] `, the picked member. */
    fun completeMention(
        text: String,
        name: String,
    ): String {
        val match = MENTION_AT_END.find(text) ?: return text
        return text.substring(0, match.range.first) + match.value.takeWhile { it != '@' } + "@$name "
    }

    private val MENTION_AT_END = Regex("""(?:^|\s)@([^\s@]*)$""")
}
