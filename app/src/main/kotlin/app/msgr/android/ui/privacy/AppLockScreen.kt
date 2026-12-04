package app.msgr.android.ui.privacy

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.msgr.android.R
import app.msgr.android.log.MsgrLogger
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressRaised
import android.provider.Settings as DeviceSettings

/**
 * The app-lock view (MSGR-3.8-ANDROID): composed by AppLockGate INSTEAD of the shell while the app is locked, so no
 * chat content exists underneath it. It is on the always-secure list — it calls SecureWindow() itself, whatever
 * block_screenshots says. It opens the device prompt at once; a failed or cancelled prompt leaves this view with its
 * "Unlock" button, and a host that cannot authenticate (no screen lock, or not a FragmentActivity) says so in
 * lock-view copy and offers an "Open device settings" button (MSGR-11.15-ANDROID); coming back resumes the activity,
 * which re-reads availability, enables Unlock and opens the prompt.
 */
@Composable
fun AppLockScreen() {
    SecureWindow()
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val available = rememberDeviceAuthAvailable(activity)
    var prompting by remember { mutableStateOf(false) }
    val title = stringResource(R.string.privacy_app_lock_prompt)
    val unlock: () -> Unit = {
        if (activity != null && available && !prompting) {
            prompting = true
            AppLockController.authenticate(activity, title) { ok ->
                prompting = false
                if (ok) AppLockController.lock.onAuthSucceeded()
            }
        }
    }
    LaunchedEffect(Unit) { unlock() }
    // Availability flipping true (screen lock just set) opens the prompt at once; `prompting` prevents a double prompt.
    LaunchedEffect(available) { if (available) unlock() }
    LockContent(available = available, onUnlock = unlock, onOpenSettings = { context.openSecuritySettings() })
}

/**
 * Opens the device's security settings, where a screen lock is set; some OEM builds have no such screen, so it falls
 * back to the top-level settings. startActivity needs no permission or <queries> entry.
 */
private fun Context.openSecuritySettings() {
    try {
        startActivity(Intent(DeviceSettings.ACTION_SECURITY_SETTINGS))
    } catch (
        // detekt SwallowedException: the fallback IS the handling; the event is logged without the exception detail.
        @Suppress("SwallowedException") e: ActivityNotFoundException,
    ) {
        MsgrLogger.warn(LOG_TAG, "security_settings_unavailable")
        startActivity(Intent(DeviceSettings.ACTION_SETTINGS))
    }
}

private const val LOG_TAG = "msgr.app_lock"

/**
 * Device-auth availability as state, re-read on every resume: a user told to set a screen lock comes back to an
 * enabled Unlock button.
 */
@Composable
private fun rememberDeviceAuthAvailable(activity: FragmentActivity?): Boolean {
    var available by remember(activity) {
        mutableStateOf(activity != null && AppLockController.authenticator.isAvailable(activity))
    }
    DisposableEffect(activity) {
        if (activity == null) return@DisposableEffect onDispose {}
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    available = AppLockController.authenticator.isAvailable(activity)
                }
            }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    return available
}

/**
 * The lock view's title, body and Unlock button; the button is enabled only while the device can authenticate. While
 * it cannot, the body says how to unlock msgr and an "Open device settings" button calls [onOpenSettings].
 */
@Composable
private fun LockContent(
    available: Boolean,
    onUnlock: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .testTag(PrivacyTags.LOCK_VIEW),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.lockViewSpacing, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.app_lock_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(if (available) R.string.app_lock_body else R.string.app_lock_unavailable),
            style = MsgrTypography.body,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = onUnlock,
            enabled = available,
            shape = RoundedCornerShape(MsgrDimens.lockButtonCorner),
            colors = accentButtonColors(),
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .accentFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.lockButtonCorner), available)
                .testTag(PrivacyTags.LOCK_UNLOCK),
        ) { Text(stringResource(R.string.app_lock_unlock), style = MsgrTypography.bodyStrong) }
        if (!available) {
            OutlinedButton(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(MsgrDimens.lockButtonCorner),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MsgrColors.accent),
                modifier =
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .pressRaised(RoundedCornerShape(MsgrDimens.lockButtonCorner))
                    .testTag(PrivacyTags.LOCK_SETTINGS),
            ) { Text(stringResource(R.string.app_lock_open_settings), style = MsgrTypography.bodyStrong) }
        }
    }
}

/** The FragmentActivity hosting this context, or null (e.g. a plain ComponentActivity test host). */
internal tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
