package app.msgr.android.ui.privacy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.nav.openSettings
import app.msgr.android.ui.theme.MsgrColors
import kotlinx.coroutines.delay

/**
 * Composes [content] only while the app is unlocked (MSGR-3.8-ANDROID); while AppLockController's lock is locked it
 * composes [AppLockScreen] INSTEAD, so the chat tree does not exist underneath the lock view. It also feeds the
 * app_lock setting to AppLockController. Until the FIRST app_lock value has loaded from msgr.db it composes a blank
 * surface — neither the shell nor the lock view — so a cold start never draws chat titles, previews or the tab
 * bar before it knows whether to lock. It fails CLOSED: if msgr.db cannot be opened (a transient SQLCipher, Keystore or
 * I/O error) the gate stays on that blank surface and retries the open with a capped backoff until app_lock has been
 * read — a failed open never shows the shell.
 */
@Composable
fun AppLockGate(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        var backoffMs = FIRST_RETRY_MS
        while (true) {
            val settings = openSettings(context)
            if (settings != null) {
                settings.appLock.collect(AppLockController::onSettings)
                break
            }
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_RETRY_MS)
        }
    }
    val lock = AppLockController.lock
    val locked by lock.locked.collectAsState()
    val settled by lock.settled.collectAsState()
    when {
        locked ->
            Box(
                modifier =
                Modifier
                    .fillMaxSize()
                    .background(MsgrColors.background),
            ) { AppLockScreen() }
        !settled -> PendingSurface()
        else -> content()
    }
}

/** What the gate shows before app_lock is known: the background colour only, nothing to read or capture. */
@Composable
private fun PendingSurface() {
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .testTag(PrivacyTags.LOCK_PENDING),
    )
}

/** First wait before re-opening msgr.db after a failed open; doubled per failure up to [MAX_RETRY_MS]. */
private const val FIRST_RETRY_MS = 250L

private const val MAX_RETRY_MS = 5_000L
