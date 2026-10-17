package app.msgr.android.ui.call

/**
 * When a video tile stops drawing its track (MSGR-8.2-ANDROID). A peer who turns their camera off sends no more frames
 * (the sender's track becomes null) rather than a signal, so a tile that has had no frame for [STALL_MS] hides its
 * video and shows the initials again instead of freezing on the last frame. Pure, so it tests on the JVM.
 */
internal object VideoStall {
    /** No frame for this long means the track has stopped: comfortably above any frame gap of a live, slow stream. */
    const val STALL_MS = 1_500L

    /** How often a showing tile checks for a stalled track. */
    const val CHECK_MS = 250L

    /** Whether a track whose latest frame arrived at [lastFrameAt] (null: none yet) has stalled at [now]. */
    fun stalled(
        lastFrameAt: Long?,
        now: Long,
    ): Boolean = lastFrameAt == null || now - lastFrameAt >= STALL_MS
}
