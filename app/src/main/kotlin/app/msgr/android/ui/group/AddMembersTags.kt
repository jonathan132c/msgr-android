package app.msgr.android.ui.group

/** Test tags for the Add members screen (MSGR-6.4-ANDROID), shared by the screen and its instrumented tests. */
object AddMembersTags {
    const val ROOT = "add_members"
    const val BACK = "add_members_back"
    const val SUBTITLE = "add_members_subtitle"
    const val SEARCH = "add_members_search"
    const val CHIPS = "add_members_chips"
    const val TAB_RECENT = "add_members_tab_recent"
    const val TAB_CONTACTS = "add_members_tab_contacts"
    const val LIST = "add_members_list"
    const val EMPTY = "add_members_empty"
    const val FIND_CONTACTS = "add_members_find_contacts"
    const val CONTACTS_NOTE = "add_members_contacts_note"
    const val ADD = "add_members_add"
    const val PROBLEM = "add_members_problem"
    const val RETRY = "add_members_retry"
    const val SHEET = "add_members_sheet"
    const val CONFIRM = "add_members_confirm"
    const val CANCEL = "add_members_cancel"
    const val DONE = "add_members_done"
    const val BACK_TO_GROUP = "add_members_back_to_group"
    const val ADD_MORE = "add_members_add_more"

    /** A person's checkbox row, by ACI (the same tag in either tab: one row identity). */
    fun row(aci: String): String = "add_members_row_$aci"

    /** A row tile's screenshot warning dot (MSGR-33.6-ANDROID), present only for a person whose flag is true. */
    fun screenshotDot(aci: String): String = "add_members_screenshot_dot_$aci"

    /** The verified badge on a row's tile (MSGR-30.2-ANDROID), present only for a verified person. */
    fun verifiedBadge(aci: String): String = "add_members_verified_$aci"

    /** A selected person's removable chip, by ACI. */
    fun chip(aci: String): String = "add_members_chip_$aci"
}
