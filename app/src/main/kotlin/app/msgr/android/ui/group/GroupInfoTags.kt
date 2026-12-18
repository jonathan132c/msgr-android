package app.msgr.android.ui.group

/** Test tags for the Group info screen (MSGR-6.2-ANDROID), shared by the screen and its instrumented tests. */
object GroupInfoTags {
    const val ROOT = "group_info"
    const val BACK = "group_info_back"
    const val EDIT = "group_info_edit"
    const val TITLE = "group_info_title"
    const val SUBTITLE = "group_info_subtitle"
    const val CHIP_CALL = "group_chip_call"
    const val CHIP_MENTIONS = "group_chip_mentions"
    const val CHIP_SEARCH = "group_chip_search"
    const val CHIP_POLL = "group_chip_poll"
    const val INVITE_LINK = "group_invite_link"
    const val INVITE_APPROVAL = "group_invite_approval"
    const val INVITE_CREATE = "group_invite_create"
    const val INVITE_SHARE = "group_invite_share"
    const val INVITE_COPY = "group_invite_copy"
    const val DISAPPEARING = "group_disappearing"
    const val REQUESTS = "group_requests"

    /** The Members header's "Add members" button (MSGR-6.4-ANDROID). */
    const val ADD_MEMBERS = "group_add_members"
    const val LEAVE = "group_leave"
    const val LEAVE_CONFIRM = "group_leave_confirm"

    /** MSGR-33.3-ANDROID: an admin's "Disband group" row, its dialog's buttons, progress and failure dialog. */
    const val DISBAND = "group_disband"
    const val DISBAND_CONFIRM = "group_disband_confirm"
    const val DISBAND_CANCEL = "group_disband_cancel"
    const val DISBAND_PROGRESS = "group_disband_progress"
    const val DISBAND_ERROR = "group_disband_error"
    const val CHOOSER = "group_permission_chooser"

    /** The Permissions card's "Require screenshot blocking" switch row and its two reasons (MSGR-33.9-ANDROID). */
    const val SCREENSHOTS = "group_screenshots"

    /** "Only admins can change this" under a member's disabled switch. */
    const val SCREENSHOTS_ADMINS_ONLY = "group_screenshots_admins_only"

    /** The same words under an admin's switch after the relay refused its change (403). */
    const val SCREENSHOTS_REFUSED = "group_screenshots_refused"

    /** A Permissions row, by its [app.msgr.core.groups.GroupPermission] name. */
    fun permission(name: String): String = "group_permission_$name"

    /** A member row, by its ACI. */
    fun member(aci: String): String = "group_member_$aci"

    /** A member row's avatar wrapper (MSGR-33.6-ANDROID), the box the screenshot warning dot is anchored to. */
    fun memberAvatar(aci: String): String = "group_member_avatar_$aci"

    /** Every row the 44dp floor is asserted on, in screen order (members are added by ACI). */
    val ROWS: List<String> =
        listOf(
            permission("EditInfo"),
            permission("AddMembers"),
            permission("SendMessages"),
            permission("PinMessages"),
            INVITE_LINK,
            DISAPPEARING,
            LEAVE,
        )
}

/** Test tags for the New group screen (MSGR-6.2-ANDROID). */
object CreateGroupTags {
    const val ROOT = "create_group"
    const val NAME = "create_group_name"
    const val CREATE = "create_group_create"
    const val PROBLEM = "create_group_problem"

    /** A member-picker row, by the candidate's ACI. */
    fun candidate(aci: String): String = "create_group_candidate_$aci"
}
