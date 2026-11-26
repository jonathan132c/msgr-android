package app.msgr.core.stories

/** Active playback time, independent of wall-clock expiry and the platform's animator scale. */
class StoryPlayback {
    var elapsedMs: Long = 0
        private set

    /** Frame intervals during hold, pause, backgrounding and loading preserve elapsed progress. */
    fun advance(deltaMs: Long, running: Boolean, motionEnabled: Boolean): Boolean {
        require(deltaMs >= 0)
        if (running && motionEnabled) elapsedMs = (elapsedMs + deltaMs).coerceAtMost(DURATION_MS)
        return running && motionEnabled && elapsedMs >= DURATION_MS
    }

    /** The reduced-motion current bar is static and half filled. */
    fun progress(motionEnabled: Boolean): Float = if (motionEnabled) elapsedMs.toFloat() / DURATION_MS else HALF

    companion object {
        const val DURATION_MS = 5_000L
        const val HALF = 0.5f
    }
}
