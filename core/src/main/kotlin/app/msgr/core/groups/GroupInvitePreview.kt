package app.msgr.core.groups

/**
 * The group preview a scanned invite link opens (MSGR-31.13-ANDROID; iOS's GroupInvitePreviewModel): the group's name
 * with Join, or — once the join lookup says the link is gone — "expired" and NO Join. The relay has no non-joining
 * lookup route, so the 410 is only observable through POST /groups/join/{linkId} itself; once seen, [Expired] is
 * terminal. Pure: the screen renders it and hands [after] each join's outcome.
 */
sealed interface GroupInvitePreview {
    /** Whether Join is offered: before a join and after one that failed — never once the invite expired. */
    val showsJoin: Boolean get() = this == Ready || this is Failed

    /** Not joined yet: Join is offered. */
    data object Ready : GroupInvitePreview

    /** A join is in flight; Join is not offered, so one tap sends one request. */
    data object Joining : GroupInvitePreview

    /** Joined [groupId] (or waiting for an admin's approval, [pending]). */
    data class Joined(
        val groupId: String,
        val pending: Boolean,
    ) : GroupInvitePreview

    /** The join lookup answered 410 or 404: the link was reset, turned off or never existed. Terminal. */
    data object Expired : GroupInvitePreview

    /** The join did not go through (offline, full, refused): Join is offered again. */
    data object Failed : GroupInvitePreview

    companion object {
        /** The preview after a join answered [outcome]. */
        fun after(outcome: GroupOutcome?): GroupInvitePreview = when (outcome) {
            is GroupOutcome.Joined -> Joined(outcome.groupId, outcome.pending)
            // The relay answers a reset (or never-minted) link 404 today, not 410: retrying cannot help either way.
            GroupFailure.InviteExpired, GroupFailure.NotFound -> Expired
            else -> Failed
        }
    }
}
