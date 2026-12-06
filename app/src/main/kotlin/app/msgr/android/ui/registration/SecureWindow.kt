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
 *
 * The ALWAYS-SECURE list (MSGR-3.8-ANDROID): these screens call SecureWindow() themselves, whatever the
 * block_screenshots setting says — the registration screens (phone, code, registration-lock PIN), the app-lock view
 * (AppLockScreen), MSGR-3.9-ANDROID's username screen with its QR code (UsernameRoute), MSGR-5.4-ANDROID's view-once
 * viewer (ViewOnceViewer, an in-window overlay for exactly this reason), the MSGR-23.11-ANDROID story viewer
 * (StoryViewerRoute, independent of block_screenshots), MSGR-31.3-ANDROID's camera and its review (CameraRoute,
 * CameraReviewRoute: a capture is never in a screenshot or the Recents thumbnail), MSGR-2.8-ANDROID's Profile screen
 * (ProfileRoute) and Find contacts with its phone numbers (FindContactsRoute), and, when its ticket lands,
 * MSGR-9.2-ANDROID's backup recovery-key view. A Compose Dialog is a separate window this
 * flag does not reach: a sensitive dialog sets DialogProperties(securePolicy = SecureFlagPolicy.SecureOn) instead
 * (RegistrationLockPinDialog, UsernameDeleteDialog).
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

/**
 * FLAG_SECURE driven by a setting (MSGR-3.5-ANDROID; the shell feeds it block_screenshots from msgr.db since
 * MSGR-3.8-ANDROID): holds the window secure through [SecureWindow] while [secure]
 * is true, and releases that hold when it turns false. Shares SecureWindow's reference count, so a registration
 * screen leaving can never clear a flag the setting still wants, nor this clear one a registration screen holds.
 */
@Composable
fun SecureWindowWhen(secure: Boolean) {
    if (secure) SecureWindow()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
