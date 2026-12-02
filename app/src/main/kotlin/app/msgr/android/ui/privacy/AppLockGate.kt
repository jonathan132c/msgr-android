package app.msgr.android.ui.privacy

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.log.MsgrLogger
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.nav.openSettings
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.core.privacy.OpenRetry
import app.msgr.core.settings.Settings
import kotlinx.coroutines.delay

/**
 * Composes [content] only while the app is unlocked (MSGR-3.8-ANDROID); while AppLockController's lock is locked it
 * composes [AppLockScreen] INSTEAD, so the chat tree does not exist underneath the lock view. It also feeds the
 * app_lock setting to AppLockController. Until the FIRST app_lock value has loaded from msgr.db it composes a blank
 * surface — neither the shell nor the lock view — so a cold start never draws chat titles, previews or the tab
 * bar before it knows whether to lock. It fails CLOSED: if msgr.db cannot be opened (a transient SQLCipher, Keystore or
 * I/O error) the gate retries the open on [OpenRetry]'s bounded backoff behind that blank surface, and once the retries
 * are spent it shows a could-not-open message with a "Try again" button that restarts them (MSGR-11.15-ANDROID). A
 * failed open never shows the shell. [open] is a test seam; production reads msgr.db's settings.
 */
@Composable
fun AppLockGate(
    open: suspend (Context) -> Settings? = ::openSettings,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val currentOpen by rememberUpdatedState(open)
    var retryKey by remember { mutableIntStateOf(0) }
    var gaveUp by remember { mutableStateOf(false) }
    LaunchedEffect(context, retryKey) {
        gaveUp = false
        val settings = openWithRetry { currentOpen(context) }
        if (settings != null) {
            settings.appLock.collect(AppLockController::onSettings)
        } else {
            MsgrLogger.warn(LOG_TAG, "settings_open_gave_up")
            gaveUp = true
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
        !settled && gaveUp -> OpenFailedSurface(onRetry = { retryKey++ })
        !settled -> PendingSurface()
        else -> content()
    }
}

/**
 * Calls [open] until it returns settings, waiting [OpenRetry]'s backoff between failures; returns null once the
 * retries are spent.
 */
private suspend fun openWithRetry(open: suspend () -> Settings?): Settings? {
    var failures = 0
    var settings = open()
    while (settings == null) {
        failures++
        val wait = OpenRetry.delayAfter(failures) ?: return null
        delay(wait)
        settings = open()
    }
    return settings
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

/**
 * What the gate shows once its automatic retries are spent and app_lock is still unknown (MSGR-11.15-ANDROID): a
 * message and a "Try again" button that restarts the retries. No chat content — the gate still fails closed.
 */
@Composable
private fun OpenFailedSurface(onRetry: () -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .testTag(PrivacyTags.LOCK_OPEN_FAILED),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.lockViewSpacing, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.app_lock_open_failed),
            style = MsgrTypography.body,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = onRetry,
            shape = RoundedCornerShape(MsgrDimens.lockButtonCorner),
            colors = accentButtonColors(),
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .accentFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.lockButtonCorner))
                .testTag(PrivacyTags.LOCK_RETRY),
        ) { Text(stringResource(R.string.app_lock_retry), style = MsgrTypography.bodyStrong) }
    }
}

private const val LOG_TAG = "msgr.app_lock"
