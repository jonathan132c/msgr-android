package app.msgr.android.ui.contacts

/** Test tags for Find contacts nodes with no unique visible text (MSGR-2.8-ANDROID). */
object FindContactsTags {
    const val ROOT = "findContacts.root"
    const val BACK = "findContacts.back"
    const val ALLOW = "findContacts.allow"
    const val PROGRESS = "findContacts.progress"
    const val RETRY = "findContacts.retry"
    const val OPEN_SETTINGS = "findContacts.openSettings"

    /** A match row's tag: its account id. */
    fun match(aci: String): String = "findContacts.match.$aci"
}
