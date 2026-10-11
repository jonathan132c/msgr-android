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

    @Test
    fun `before the first app_lock value the lock is not settled, so the gate shows no content`() {
        assertEquals(false, lock.settled.value, "settled before any app_lock value: ${lock.settled.value}")
        assertEquals(false, lock.locked.value, "locked before any app_lock value: ${lock.locked.value}")
    }

    @Test
    fun `a first value of on locks before it settles, and a first value of off settles unlocked`() {
        lock.onFirstSetting(enabled = true)
        assertEquals(true, lock.locked.value, "locked after a first value of on: ${lock.locked.value}")
        assertEquals(true, lock.settled.value, "settled after a first value of on: ${lock.settled.value}")

        val off = AppLock(clock = { now })
        off.onFirstSetting(enabled = false)
        assertEquals(false, off.locked.value, "locked after a first value of off: ${off.locked.value}")
        assertEquals(true, off.settled.value, "settled after a first value of off: ${off.settled.value}")
    }

    @Test
    fun `only the first value counts - a later on does not relock an unlocked app`() {
        lock.onFirstSetting(enabled = true)
        lock.onAuthSucceeded()
        lock.onFirstSetting(enabled = true)
        assertEquals(false, lock.locked.value, "relocked by a second value: ${lock.locked.value}")
    }

    @Test
    fun `nothing but the first app_lock value settles - background and foreground leave it pending`() {
        assertEquals(false, lock.settled.value, "settled before any value: ${lock.settled.value}")
        cycle(31_000)
        assertEquals(false, lock.settled.value, "settled by a background/foreground cycle: ${lock.settled.value}")
        lock.onFirstSetting(enabled = false)
        assertEquals(true, lock.settled.value, "settled after the first value: ${lock.settled.value}")
    }

    @Test
    fun `a first value of on that arrives late - after a failed msgr db open - still locks`() {
        // A failed open settles nothing (AppLockGate retries); the value read on the retry decides.
        assertEquals(false, lock.settled.value, "settled while the setting was unreadable: ${lock.settled.value}")
        lock.onFirstSetting(enabled = true)
        assertEquals(true, lock.locked.value, "locked after a late first value of on: ${lock.locked.value}")
        assertEquals(true, lock.settled.value, "settled after a late first value of on: ${lock.settled.value}")
    }
}
