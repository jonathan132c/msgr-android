package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-2.14-ANDROID: [ProfileRefresh] on a pinned clock — the staleness window's boundary (expiry) and the cases that
 * are due whatever the window says (never fetched, clock moved back) are separate tests; nothing here sleeps.
 */
class ProfileRefreshTest {
    private val key = ProfileKey.generate()

    private fun fetched(at: Long?) = ContactProfile(A, profileKey = key, name = "Ada", fetchedAt = at)

    @Test
    fun `a profile fetched one millisecond inside the window is not due`() {
        val now = T0 + ProfileRefresh.REFRESH_AFTER_MS - 1

        assertFalse(ProfileRefresh.isDue(fetched(T0), now), "due at window-1ms (now=$now, fetchedAt=$T0)")
    }

    @Test
    fun `a profile fetched exactly one window ago is due`() {
        val now = T0 + ProfileRefresh.REFRESH_AFTER_MS

        assertTrue(ProfileRefresh.isDue(fetched(T0), now), "not due at the window (now=$now, fetchedAt=$T0)")
    }

    @Test
    fun `a profile with a key that was never opened is due at once`() {
        assertTrue(ProfileRefresh.isDue(fetched(null), T0), "never-fetched contact not due")
    }

    @Test
    fun `a fetch dated after now is due, so a clock moved back cannot freeze an old picture`() {
        assertTrue(ProfileRefresh.isDue(fetched(T0), T0 - 1), "future-dated fetch not due")
    }

    @Test
    fun `a contact without a shared key, or no contact at all, is never due`() {
        assertFalse(ProfileRefresh.isDue(ContactProfile(A, username = "ada.07"), T0), "keyless contact due")
        assertFalse(ProfileRefresh.isDue(null, T0), "unknown contact due")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
    }
}
