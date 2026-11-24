package app.msgr.android.ui.calls

/** Test tags for the Calls tab and the shell's return-to-call banner (MSGR-8.7-ANDROID). */
object CallsTags {
    /** The history list (present only when there is history). */
    const val LIST = "calls.list"

    /** The empty state (present only when there is no history). */
    const val EMPTY = "calls.empty"

    /** The failed-load state (MSGR-11.45-ANDROID: msgr.db could not be opened), present only after a failed open. */
    const val ERROR = "calls.error"

    /** The failed-load state's "Try again", which opens msgr.db again. */
    const val RETRY = "calls.retry"

    /** The shell's return-to-call banner, shown while a call rings or lasts. */
    const val RETURN_BANNER = "calls.returnBanner"

    /** One history row, by its call row's message id. */
    fun row(id: String): String = "calls.row.$id"

    /** The clickable row body that opens its conversation (separate from the callback buttons). */
    fun open(id: String): String = "calls.open.$id"

    /** A row's peer name. */
    fun title(id: String): String = "calls.title.$id"

    /** A row's outcome line ("Missed voice call"). */
    fun label(id: String): String = "calls.label.$id"

    /** A row's time ("14:05", "Yesterday"). */
    fun time(id: String): String = "calls.time.$id"

    /** A row's duration ("1:05"), present only for a call that connected. */
    fun duration(id: String): String = "calls.duration.$id"

    /** A row's voice callback button. */
    fun voice(id: String): String = "calls.voice.$id"

    /** A row's video callback button. */
    fun video(id: String): String = "calls.video.$id"
}
