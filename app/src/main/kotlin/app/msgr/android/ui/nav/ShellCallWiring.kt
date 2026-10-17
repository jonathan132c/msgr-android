package app.msgr.android.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.calls.CallLaunch
import app.msgr.android.ui.call.CallRoute

// Shell pieces added by MSGR-8.2-ANDROID: the call screen, reached from the conversation header's call buttons, a call
// notification (Answer, or its full-screen intent) and the ongoing-call notification — all through CallLaunch.

/** The call screen, full screen inside [MsgrShell]'s NavHost; it pops itself once the call is over. */
internal fun NavGraphBuilder.callDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CALL) {
        CallRoute(onClose = { navController.popBackStack(MsgrRoutes.CALL, inclusive = true) })
    }
}

/**
 * Opens the call screen whenever a call request is waiting (MSGR-8.2-ANDROID), once the shell is on screen — after any
 * app-lock unlock, like a tapped message notification. The call screen consumes the request.
 */
@Composable
internal fun CallLaunchEffect(navController: NavHostController) {
    val request by CallLaunch.request.collectAsState()
    LaunchedEffect(request) {
        if (request != null && navController.currentDestination?.route != MsgrRoutes.CALL) {
            navController.navigate(MsgrRoutes.CALL) { launchSingleTop = true }
        }
    }
}
