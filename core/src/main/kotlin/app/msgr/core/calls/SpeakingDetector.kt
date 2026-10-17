package app.msgr.core.calls

/**
 * The "speaking" label rule (MSGR-8.2-ANDROID): a participant is speaking once their audio level has stayed above
 * [threshold] for [holdMs] without a dip, and stops the moment it drops below. Fed one level sample at a time with
 * the injected [clock]'s time; the level itself is never stored or logged — only the boolean leaves this class.
 */
class SpeakingDetector(
    private val clock: () -> Long,
    private val threshold: Double = THRESHOLD,
    private val holdMs: Long = HOLD_MS,
) {
    private var aboveSince: Long? = null

    /** True while the participant counts as speaking. */
    var speaking: Boolean = false
        private set

    /** Feeds one audio [level] (0.0 to 1.0, libwebrtc's audioLevel); returns [speaking] after it. */
    @Synchronized
    fun onLevel(level: Double): Boolean {
        val now = clock()
        if (level > threshold) {
            val since = aboveSince ?: now.also { aboveSince = it }
            speaking = now - since >= holdMs
        } else {
            aboveSince = null
            speaking = false
        }
        return speaking
    }

    /** The defaults the call screen uses. */
    companion object {
        /** Above this audioLevel counts as voice (libwebrtc reports 0.0..1.0; background noise sits well below). */
        const val THRESHOLD = 0.05

        /** The level must stay above the threshold this long before "speaking" shows. */
        const val HOLD_MS = 300L
    }
}
