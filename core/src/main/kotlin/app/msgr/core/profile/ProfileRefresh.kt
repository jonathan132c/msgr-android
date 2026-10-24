package app.msgr.core.profile

/**
 * When a contact's profile is fetched again although their key did not change (MSGR-2.14-ANDROID). A peer shares its
 * profile key once, so before this a profile was fetched only on a changed key: a picture set or changed later — or a
 * profile published after the key arrived — never reached this device. Now opening the conversation asks this rule,
 * and a profile fetched [REFRESH_AFTER_MS] or longer ago (or never opened) is fetched again, which is "the next profile
 * fetch" a changed picture shows after. Pure, on the caller's clock, so the rule unit-tests on the JVM.
 */
object ProfileRefresh {
    /** How long a fetched profile is trusted before the next conversation open refetches it: one hour. */
    const val REFRESH_AFTER_MS: Long = 60L * 60L * 1_000L

    /**
     * True when [contact]'s profile should be fetched at [now]: there is a key to open it with, and it was never
     * fetched, was fetched [REFRESH_AFTER_MS] or more ago, or is dated after [now] (the clock moved back).
     */
    fun isDue(
        contact: ContactProfile?,
        now: Long,
    ): Boolean {
        val fetchedAt = contact?.fetchedAt
        return when {
            contact?.profileKey == null -> false
            fetchedAt == null -> true
            else -> now < fetchedAt || now - fetchedAt >= REFRESH_AFTER_MS
        }
    }
}
