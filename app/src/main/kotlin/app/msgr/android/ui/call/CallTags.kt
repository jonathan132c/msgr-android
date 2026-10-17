package app.msgr.android.ui.call

/** Test tags of the call screen (MSGR-8.2-ANDROID), for nodes that carry no text or description of their own. */
object CallTags {
    /** The header's title column (peer name over the status line), one merged node. */
    const val TITLE = "call.title"

    /** The running duration (or "Calling…"). */
    const val DURATION = "call.duration"

    /** The large remote tile and the small self tile. */
    const val REMOTE_TILE = "call.tile.remote"
    const val SELF_TILE = "call.tile.self"

    /** The bottom control bar. */
    const val CONTROLS = "call.controls"
}
