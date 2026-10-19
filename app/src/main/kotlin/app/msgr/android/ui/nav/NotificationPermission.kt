package app.msgr.android.ui.nav

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import app.msgr.android.notify.PendingOpen
import kotlinx.coroutines.flow.first

/** Whether this process already asked; the system itself stops showing the dialog after two refusals. */
private object NotificationAsk {
    @Volatile
    var asked = false
}

/**
 * Asks for POST_NOTIFICATIONS once per process on API 33+ (MSGR-3.7-ANDROID), from the shell — so a user still
 * registering is never interrupted. A refusal only means background messages arrive without a notification.
 */
@Composable
internal fun RequestNotificationPermissionOnce() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!granted && !NotificationAsk.asked) {
            NotificationAsk.asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/**
 * MSGR-3.7-ANDROID: a tapped message notification opens its conversation once the shell is on screen (after any
 * app-lock unlock, since the gate composes the shell only then), and the shell asks for POST_NOTIFICATIONS once.
 */
@Composable
internal fun NotificationEffects(navController: NavHostController) {
    val pendingOpen by PendingOpen.conversationId.collectAsState()
    LaunchedEffect(navController, pendingOpen) {
        pendingOpen?.let { id ->
            // Scaffold can compose this effect before its NavHost installs the graph.
            navController.currentBackStackEntryFlow.first()
            navController.openConversation(id)
            PendingOpen.consume(id)
        }
    }
    RequestNotificationPermissionOnce()
}
