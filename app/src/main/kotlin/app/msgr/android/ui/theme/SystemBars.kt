package app.msgr.android.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/**
 * Re-styles the edge-to-edge system bars for the resolved appearance whenever [dark] changes (MSGR-25.3-ANDROID): dark
 * icons over a light app, light icons over a dark one. MainActivity's first enableEdgeToEdge reads the launch
 * configuration only, so a live toggle needs this. The navigation scrims are the activity library's own defaults for
 * three-button navigation.
 */
@Composable
fun SystemBarsFollowTheme(
    activity: ComponentActivity,
    dark: Boolean,
) {
    DisposableEffect(activity, dark) {
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(NAV_SCRIM_LIGHT, NAV_SCRIM_DARK) { dark },
        )
        onDispose {}
    }
}

/** Fully transparent ARGB. */
private const val TRANSPARENT = 0

/** androidx.activity's EdgeToEdge defaults (private there): white at 90 %, #1B1B1B at 50 %, as ARGB ints. */
private const val NAV_SCRIM_LIGHT = 0xE6FFFFFF.toInt()
private const val NAV_SCRIM_DARK = 0x801B1B1B.toInt()
