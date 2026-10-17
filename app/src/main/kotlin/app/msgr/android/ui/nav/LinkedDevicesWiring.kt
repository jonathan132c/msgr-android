package app.msgr.android.ui.nav

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.ui.devices.LinkDeviceRoute
import app.msgr.android.ui.devices.LinkedDevicesRoute

/**
 * Settings → Privacy → Linked devices and its link flow (MSGR-7.2-ANDROID), registered inside [MsgrShell]'s NavHost
 * by settingsDestinations. "Back to privacy" pops to Privacy; the link flow pops back to the list, on success too —
 * the list re-reads GET /devices, so the new device appears there.
 */
internal fun NavGraphBuilder.linkedDevicesDestinations(navController: NavHostController) {
    composable(MsgrRoutes.SETTINGS_LINKED_DEVICES) {
        LinkedDevicesRoute(
            onBack = { navController.popBackStack() },
            onLink = { navController.navigate(MsgrRoutes.SETTINGS_LINK_DEVICE) },
        )
    }
    composable(MsgrRoutes.SETTINGS_LINK_DEVICE) { entry ->
        LinkDeviceRoute(
            onBack = { navController.popBackStack() },
            onLinked = { navController.popBackStack() },
            lifecycleOwner = entry,
        )
    }
}
