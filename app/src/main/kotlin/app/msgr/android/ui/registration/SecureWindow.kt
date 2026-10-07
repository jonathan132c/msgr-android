package app.msgr.android.ui.registration

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import app.msgr.android.R

/**
 * Sets FLAG_SECURE on the hosting window (no screenshots, no recents thumbnail, blank on non-secure displays)
 * for as long as this composable is in the composition. Holds are reference-counted on the window, because during
 * a navigation transition the next sensitive screen enters before the previous one leaves — a plain clear-on-dispose
 * would strip the flag from the screen still showing. The last hold to leave clears it, so the chat shell runs clear.
 */
@Composable
fun SecureWindow() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val decor = window?.decorView
        if (window != null && decor != null) {
            val holds = (decor.getTag(R.id.msgr_secure_window_holds) as? Int) ?: 0
            decor.setTag(R.id.msgr_secure_window_holds, holds + 1)
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (window != null && decor != null) {
                val remaining = ((decor.getTag(R.id.msgr_secure_window_holds) as? Int) ?: 1) - 1
                decor.setTag(R.id.msgr_secure_window_holds, remaining)
                if (remaining <= 0) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
