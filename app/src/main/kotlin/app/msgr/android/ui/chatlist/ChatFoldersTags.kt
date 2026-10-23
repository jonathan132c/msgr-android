package app.msgr.android.ui.chatlist

/** Test tags for Chat folders nodes that need more than their visible text to be told apart (MSGR-3.14-ANDROID). */
object ChatFoldersTags {
    /** The screen itself: proof the Edit folders navigation settled. */
    const val SCREEN = "folders.screen"

    /** The in-screen undo bar ('Deleted "Work"' + Undo). */
    const val UNDO_BAR = "folders.undoBar"

    /** The delete confirmation sheet. */
    const val DELETE_SHEET = "folders.deleteSheet"

    /** The create / rename sheet and its name field. */
    const val NAME_SHEET = "folders.nameSheet"
    const val NAME_FIELD = "folders.nameField"

    /** One user folder's row, by name. */
    fun row(name: String): String = "folders.row.$name"
}
