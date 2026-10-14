package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** A failed contact-profile fetch retries on its own (MSGR-2.8-ANDROID): the triggering key share never repeats. */
class ProfileFetchRetryTest {
    @Test
    fun `transient failures retry after 30 s, 2 min and 10 min, then stop`() {
        val transient =
            listOf(ProfileFailure.NetworkUnavailable, ProfileFailure.RateLimited, ProfileFailure.Rejected(503))
        transient.forEach { failure ->
            val result = ProfileSyncResult.Failed(failure)
            val delays = (1..4).map { ProfileFetchRetry.delayAfter(it, result) }
            assertEquals(listOf(30_000L, 120_000L, 600_000L, null), delays, "delays after $failure")
        }
    }

    @Test
    fun `failures that would repeat, and finished fetches, never retry`() {
        val final =
            listOf(
                ProfileSyncResult.Failed(ProfileFailure.Unauthorized),
                ProfileSyncResult.Failed(ProfileFailure.InvalidAci),
                ProfileSyncResult.Failed(ProfileFailure.InvalidResponse),
                ProfileSyncResult.Failed(ProfileFailure.Rejected(403)),
                ProfileSyncResult.Updated,
                ProfileSyncResult.NotFound,
                ProfileSyncResult.Undecryptable,
            )
        final.forEach { result -> assertNull(ProfileFetchRetry.delayAfter(1, result), "delay after $result") }
    }
}
