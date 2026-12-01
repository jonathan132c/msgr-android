package app.msgr.android.ui.share

/** Test tags of the share-sheet conversation picker (MSGR-28.3-ANDROID). */
object ShareTags {
    /** The picker sheet's content column. */
    const val PICKER = "share.picker"

    /** The line shown when no conversation can take the share. */
    const val EMPTY = "share.picker.empty"

    /** The spinner shown while msgr.db opens. */
    const val LOADING = "share.picker.loading"

    /** The line shown when msgr.db could not be opened. */
    const val FAILED = "share.picker.failed"

    /** The Try again row after a failed open. */
    const val RETRY = "share.picker.retry"

    /** The picker's Cancel button. */
    const val CANCEL = "share.picker.cancel"

    /** The picker row of conversation [id]. */
    fun row(id: String): String = "share.row.$id"
}
