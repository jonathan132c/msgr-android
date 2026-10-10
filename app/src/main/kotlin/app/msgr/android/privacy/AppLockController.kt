package app.msgr.android.privacy

import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.msgr.core.privacy.AppLock

/**
 * The process-wide app lock (MSGR-3.8-ANDROID): :core's [AppLock] driven by ProcessLifecycleOwner, so "the app was in
 * the background" means every activity was stopped, not one screen being covered. The shell's AppLockGate composes
 * the lock view instead of any content while [lock] is locked.
 */
object AppLockController {
    /** Mirrors the app_lock setting; [AppLock] reads it at every foreground. */
    @Volatile
    var enabled: Boolean = false
        private set

    /** The lock itself; replaced only by [resetForTest]. */
    @Volatile
    var lock: AppLock = newLock()
        private set

    /** Who answers the unlock prompt; BiometricPrompt in production. */
    @Volatile
    var authenticator: DeviceAuthenticator = BiometricDeviceAuthenticator
        @VisibleForTesting set

    @Volatile
    private var authenticating = false

    private var installed = false

    private val processObserver =
        object : DefaultLifecycleObserver {
            // While our own prompt is up (a device-credential screen can stop the activity), time away is not
            // "the app was backgrounded": a slow PIN entry must not lock the app the moment it succeeds.
            override fun onStop(owner: LifecycleOwner) {
                if (!authenticating) lock.onBackground()
            }

            override fun onStart(owner: LifecycleOwner) = lock.onForeground()
        }

    /** Starts observing the process lifecycle; idempotent, so every MainActivity.onCreate may call it. */
    @MainThread
    fun install() {
        if (installed) return
        installed = true
        ProcessLifecycleOwner.get().lifecycle.addObserver(processObserver)
    }

    /**
     * Follows the app_lock setting. The FIRST value of the process settles [lock] (locking at once when on — see
     * AppLock.onFirstSetting); until then AppLockGate composes neither the shell nor the lock view.
     */
    fun onSettings(appLock: Boolean) {
        enabled = appLock
        lock.onFirstSetting(appLock)
    }

    /** msgr.db could not be opened, so app_lock cannot be read: release the gate (AppLock.onSettingUnavailable). */
    fun onSettingsUnavailable() {
        lock.onSettingUnavailable()
    }

    /** Runs [authenticator] over [activity], pausing the background clock while the prompt is showing. */
    fun authenticate(
        activity: FragmentActivity,
        title: String,
        onResult: (Boolean) -> Unit,
    ) {
        authenticating = true
        authenticator.authenticate(activity, title) { ok ->
            authenticating = false
            onResult(ok)
        }
    }

    /** Back to a fresh process's state: unlocked, app lock off, no setting seen, the production authenticator. */
    @VisibleForTesting
    fun resetForTest() {
        lock = newLock()
        enabled = false
        authenticating = false
        authenticator = BiometricDeviceAuthenticator
    }

    // elapsedRealtime, not the wall clock: a clock set backwards while backgrounded must not shrink the time away.
    private fun newLock(): AppLock = AppLock(clock = SystemClock::elapsedRealtime, isEnabled = { enabled })
}
