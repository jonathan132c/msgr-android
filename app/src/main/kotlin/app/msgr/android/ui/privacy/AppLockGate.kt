package app.msgr.android.ui.privacy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.nav.rememberPrivacySettings
import app.msgr.android.ui.theme.MsgrColors

/**
 * Composes [content] only while the app is unlocked (MSGR-3.8-ANDROID); while AppLockController's lock is locked it
 * composes [AppLockScreen] INSTEAD, so the chat tree does not exist underneath the lock view. It also feeds the
 * app_lock setting to AppLockController. It never waits for msgr.db: until the setting loads, app lock reads as off,
 * and the first value (when on) locks at once — the cold-start rule.
 */
@Composable
fun AppLockGate(content: @Composable () -> Unit) {
    val settings = rememberPrivacySettings()
    LaunchedEffect(settings) { settings?.appLock?.collect(AppLockController::onSettings) }
    val lock = AppLockController.lock
    val locked by lock.locked.collectAsState()
    if (locked) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .background(MsgrColors.background),
        ) { AppLockScreen() }
    } else {
        content()
    }
}
