package app.msgr.core.privacy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The app lock's 30 s grace, pinned with an injected clock (MSGR-3.8-ANDROID). */
class AppLockTest {
    private val start = 1_700_000_000_000L
    private var now = start
    private val lock = AppLock(clock = { now })

    private fun cycle(awayMs: Long) {
        lock.onBackground()
        now += awayMs
        lock.onForeground()
    }

    @Test
    fun `back after 29 s stays unlocked, after 31 s locks, and authenticating unlocks`() {
        cycle(29_000)
        assertEquals(false, lock.locked.value, "locked after 29 s away: ${lock.locked.value}")

        cycle(31_000)
        assertEquals(true, lock.locked.value, "locked after 31 s away: ${lock.locked.value}")

        lock.onAuthSucceeded()
        assertEquals(false, lock.locked.value, "locked after onAuthSucceeded: ${lock.locked.value}")
    }

    @Test
    fun `exactly 30 s away does not lock - the grace is strictly more than 30 s`() {
        cycle(30_000)
        assertEquals(false, lock.locked.value, "locked after exactly 30 s: ${lock.locked.value}")

        cycle(30_001)
        assertEquals(true, lock.locked.value, "locked after 30.001 s: ${lock.locked.value}")
    }

    @Test
    fun `app lock off never locks however long the app was away`() {
        val off = AppLock(clock = { now }, isEnabled = { false })
        off.onBackground()
        now += 3_600_000
        off.onForeground()
        assertEquals(false, off.locked.value, "locked with app lock off: ${off.locked.value}")
    }

    @Test
    fun `a foreground with no earlier background does not lock`() {
        now += 3_600_000
        lock.onForeground()
        assertEquals(false, lock.locked.value, "locked on a first foreground: ${lock.locked.value}")
    }

    @Test
    fun `the background timestamp is used once - a second foreground does not re-measure it`() {
        cycle(10_000)
        now += 60_000
        lock.onForeground()
        assertEquals(false, lock.locked.value, "locked by a stale timestamp: ${lock.locked.value}")
    }

    @Test
    fun `lockNow locks at once and authenticating unlocks`() {
        lock.lockNow()
        assertEquals(true, lock.locked.value, "locked after lockNow: ${lock.locked.value}")
        lock.onAuthSucceeded()
        assertEquals(false, lock.locked.value, "locked after onAuthSucceeded: ${lock.locked.value}")
    }
}
