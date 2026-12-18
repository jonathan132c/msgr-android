package app.msgr.android.ui.group

import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.PermissionLevel

/** What the Group info screen's controls do; [GroupInfoRoute] turns them into GroupRuntime calls and navigation. */
// detekt TooManyFunctions: one event per control on the Group artboard; the route implements them as one object.
@Suppress("TooManyFunctions")
interface GroupInfoActions {
    /** "Back to chats". */
    fun onBack()

    /** "Edit" (enabled only when editInfo admits the caller). */
    fun onEdit()

    /** The Mentions chip: list the messages that mention this account. */
    fun onMentions()

    /** The Search chip: filter this group's messages on this device. */
    fun onSearch()

    /** An admin picked [level] for [permission] in a Permissions chooser. */
    fun onPermission(
        permission: GroupPermission,
        level: PermissionLevel,
    )

    /** The invite link's admin-approval switch. */
    fun onApproval(on: Boolean)

    /** The Permissions card's "Require screenshot blocking" switch (MSGR-33.9-ANDROID; admins only). */
    fun onBlockScreenshotters(on: Boolean) = Unit

    /** "Create link": mint a new invite link. */
    fun onCreateLink()

    /** "Share" the invite link. */
    fun onShareLink()

    /** "Copy" the invite link. */
    fun onCopyLink()

    /** "Disappearing messages": open the timer picker (the value lives in the group state). */
    fun onTimer()

    /** The Members header's "Add members" (MSGR-6.4-ANDROID; shown only when addMembers admits the caller). */
    fun onAddMembers()

    /** An admin's long-press menu: "Make admin" for [aci]. */
    fun onMakeAdmin(aci: String)

    /** An admin's long-press menu: "Remove" [aci]. */
    fun onRemove(aci: String)

    /** Approve pending join [aci]. */
    fun onApprove(aci: String)

    /** Reject pending join [aci]. */
    fun onReject(aci: String)

    /** "Leave group", confirmed. */
    fun onLeave()

    /** "Disband group", confirmed with "Disband" (MSGR-33.3-ANDROID; admins only). "Cancel" never calls it. */
    fun onDisband() = Unit

    /** The disband failure dialog's "Close" (MSGR-33.3-ANDROID). */
    fun onDisbandErrorClosed() = Unit
}
