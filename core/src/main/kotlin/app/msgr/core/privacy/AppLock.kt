package app.msgr.core.privacy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app lock's rule (MSGR-3.8-ANDROID), pure JVM so the 30 s grace is pinned by a test with an injected [clock]
 * (the same idea as ChatTimeFormatter's): [onBackground] records the time, and [onForeground] locks when strictly
 * more than [graceMs] has passed since then and [isEnabled] says app lock is on. :app drives it from
 * ProcessLifecycleOwner and composes the lock view INSTEAD of the shell while [locked] is true. Until [settled] (the
 * first app_lock value, or its failure to load), :app composes neither: a cold start must not draw the shell for the
 * frames before it knows whether to lock.
 */
class AppLock(
    private val clock: () -> Long,
    private val graceMs: Long = DEFAULT_GRACE_MS,
    private val isEnabled: () -> Boolean = { true },
) {
    private val lockedState = MutableStateFlow(false)

    private val settledState = MutableStateFlow(false)

    @Volatile
    private var backgroundedAt: Long? = null

    /** True while the app must show the lock view rather than any content. */
    val locked: StateFlow<Boolean> = lockedState.asStateFlow()

    /** False until the first app_lock value (or its failure to load) arrives; nothing may be shown before. */
    val settled: StateFlow<Boolean> = settledState.asStateFlow()

    /**
     * The process's first app_lock value; later calls do nothing. On means lock now: a process killed while
     * backgrounded comes back with no [onBackground] timestamp to measure the grace from, so a cold start is "away too
     * long". [locked] is set BEFORE [settled], so a reader never sees settled-and-unlocked on the way to locked.
     */
    @Synchronized
    fun onFirstSetting(enabled: Boolean) {
        if (settledState.value) return
        if (enabled) lockedState.value = true
        settledState.value = true
    }

    /**
     * The app_lock setting could not be read (msgr.db failed to open): settle unlocked. Holding the neutral surface
     * forever would brick the app, and with msgr.db unreadable there is no chat content to show behind it.
     */
    @Synchronized
    fun onSettingUnavailable() {
        settledState.value = true
    }

    /** The app went to the background (every activity stopped): remember when. */
    fun onBackground() {
        backgroundedAt = clock()
    }

    /**
     * The app came back. Locks when app lock is on and more than [graceMs] passed since [onBackground]; the
     * timestamp is forgotten either way, and with no earlier [onBackground] (first start) nothing happens.
     */
    fun onForeground() {
        val since = backgroundedAt ?: return
        backgroundedAt = null
        if (isEnabled() && clock() - since > graceMs) lockedState.value = true
    }

    /** The user authenticated (biometric or device credential): unlock. */
    fun onAuthSucceeded() {
        lockedState.value = false
    }

    /**
     * Locks at once, whatever the clock says. :app calls it once per process when app lock is on, because a process
     * killed while backgrounded comes back with no [onBackground] timestamp to measure the grace from.
     */
    fun lockNow() {
        lockedState.value = true
    }

    /** The grace the ticket names. */
    companion object {
        /** 30 s: a return within this long (inclusive) does not lock. */
        const val DEFAULT_GRACE_MS = 30_000L
    }
}
