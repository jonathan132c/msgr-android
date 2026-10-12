package app.msgr.core.privacy

/**
 * How the app-lock gate retries opening msgr.db before app_lock is known (MSGR-11.15-ANDROID). Pure JVM so the schedule
 * is pinned by a test: the wait doubles from [FIRST_DELAY_MS] up to [MAX_DELAY_MS], and after [MAX_FAILURES] failed
 * opens it gives up — a persistent failure (a corrupt database, a lost Keystore key) is surfaced to the user with a
 * manual retry instead of retrying silently forever behind a blank screen. Giving up never shows content: the gate
 * still fails closed.
 */
object OpenRetry {
    /** The wait after the first failed open. */
    const val FIRST_DELAY_MS = 250L

    /** The longest wait between two opens. */
    const val MAX_DELAY_MS = 5_000L

    /** Failed opens after which the gate stops retrying on its own (about 7.75 s of waiting in total). */
    const val MAX_FAILURES = 6

    /**
     * The wait before the next open after [failures] consecutive failed opens (1 for the first failure), or null once
     * [failures] has reached [MAX_FAILURES] — give up and ask the user.
     */
    fun delayAfter(failures: Int): Long? {
        require(failures >= 1) { "failures must be at least 1, was $failures" }
        if (failures >= MAX_FAILURES) return null
        var delayMs = FIRST_DELAY_MS
        repeat(failures - 1) { delayMs = (delayMs * 2).coerceAtMost(MAX_DELAY_MS) }
        return delayMs
    }
}
