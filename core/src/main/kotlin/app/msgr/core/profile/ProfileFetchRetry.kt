package app.msgr.core.profile

/**
 * When a failed contact-profile fetch is tried again (MSGR-2.8-ANDROID). The peer shares its key once, so a fetch that
 * fails right after it (offline, 429, 5xx) gets no second trigger from the key share; this bounded backoff is that
 * second trigger. Only transient failures retry: a refused credential, a malformed ACI or response, or another 4xx
 * would fail the same way again. Pure, so the rule unit-tests on the JVM.
 */
object ProfileFetchRetry {
    /** Waits before the 2nd, 3rd and 4th attempts: 30 s, 2 min, 10 min. */
    val DELAYS_MS: List<Long> = listOf(30_000L, 120_000L, 600_000L)

    private const val SERVER_ERROR = 500

    /**
     * How long to wait before trying again after [result], the outcome of attempt number [attempt] (1-based), or null
     * when the fetch is finished: it succeeded, cannot succeed by retrying, or used every retry.
     */
    fun delayAfter(
        attempt: Int,
        result: ProfileSyncResult,
    ): Long? {
        val failure = (result as? ProfileSyncResult.Failed)?.failure
        return if (failure != null && transient(failure)) DELAYS_MS.getOrNull(attempt - 1) else null
    }

    private fun transient(failure: ProfileFailure): Boolean = when (failure) {
        ProfileFailure.NetworkUnavailable, ProfileFailure.RateLimited -> true
        is ProfileFailure.Rejected -> failure.status >= SERVER_ERROR
        ProfileFailure.Unauthorized, ProfileFailure.InvalidAci, ProfileFailure.InvalidResponse -> false
    }
}
