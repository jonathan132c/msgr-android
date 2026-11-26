package app.msgr.android.ui.stories

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.msgr.android.ui.theme.StoryViewerDimens

/**
 * Scopes the status-bar icon appearance to the viewer's header (MSGR-11.188-ANDROID): light icons while
 * [StoryViewerDimens.lightStatusBarIcons] says so, the captured app-wide value back when the viewer leaves.
 * SystemBarsFollowTheme stays the one app-wide owner; keying on [dark] too makes a live theme switch, which re-runs
 * that rule first, re-apply this override in the same apply pass (every dispose runs before any new effect).
 */
@Composable
internal fun StoryViewerStatusBarIcons(
    dark: Boolean,
    overTextStory: Boolean,
) {
    val view = LocalView.current
    val lightIcons = StoryViewerDimens.lightStatusBarIcons(dark, overTextStory)
    DisposableEffect(view, dark, lightIcons) {
        val window = view.context.findActivity()?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = !lightIcons
        onDispose {
            if (bars != null && before != null) bars.isAppearanceLightStatusBars = before
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
