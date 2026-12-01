package app.msgr.android.ui.share

/** Test tags of the share-sheet conversation picker (MSGR-28.3-ANDROID). */
object ShareTags {
    /** The picker sheet's content column. */
    const val PICKER = "share.picker"

    /** The line shown when no conversation can take the share. */
    const val EMPTY = "share.picker.empty"

    /** The picker's Cancel button. */
    const val CANCEL = "share.picker.cancel"

    /** The picker row of conversation [id]. */
    fun row(id: String): String = "share.row.$id"
}
