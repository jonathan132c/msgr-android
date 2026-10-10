package app.msgr.android.ui.privacy

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.msgr.android.R
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/**
 * The app-lock view (MSGR-3.8-ANDROID): composed by AppLockGate INSTEAD of the shell while the app is locked, so no
 * chat content exists underneath it. It is on the always-secure list — it calls SecureWindow() itself, whatever
 * block_screenshots says. It opens the device prompt at once; a failed or cancelled prompt leaves this view with its
 * "Unlock" button, and a host that cannot authenticate (no screen lock, or not a FragmentActivity) says so.
 */
@Composable
fun AppLockScreen() {
    SecureWindow()
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val available = activity != null && AppLockController.authenticator.isAvailable(activity)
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
            text = stringResource(if (available) R.string.app_lock_body else R.string.privacy_auth_unavailable),
            style = MsgrTypography.body,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = unlock,
            enabled = available,
            shape = RoundedCornerShape(MsgrDimens.lockButtonCorner),
            colors =
            ButtonDefaults.buttonColors(
                containerColor = MsgrColors.accent,
                contentColor = MsgrColors.onAccent,
            ),
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .testTag(PrivacyTags.LOCK_UNLOCK),
        ) { Text(stringResource(R.string.app_lock_unlock), style = MsgrTypography.bodyStrong) }
    }
}

/** The FragmentActivity hosting this context, or null (e.g. a plain ComponentActivity test host). */
internal tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
