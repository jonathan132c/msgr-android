package app.msgr.android

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.msgr.android.calls.CallLaunch
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.notify.InAppBannerController
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.notify.PendingOpen
import app.msgr.android.privacy.AppLockController
import app.msgr.android.share.PendingShare
import app.msgr.android.ui.group.PendingJoin
import app.msgr.android.ui.nav.MsgrNavHost
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.SystemBarsFollowTheme
import app.msgr.android.ui.theme.rememberResolvedDarkTheme
import app.msgr.android.ui.theme.rememberSavedAppearance
import app.msgr.core.groups.GroupLinks
import kotlinx.coroutines.launch

/**
 * The only launcher entry point; stays thin — it hosts the Compose shell and delegates everything else. A
 * FragmentActivity (still a ComponentActivity, so setContent and edge-to-edge are unchanged) because the app lock's
 * BiometricPrompt hosts on one (MSGR-3.8-ANDROID). A tapped message notification (MSGR-3.7-ANDROID) arrives as an
 * extra, handed to [PendingOpen] for the shell to act on; a group invite link (MSGR-6.2-ANDROID) is handed to
 * [PendingJoin] the same way, and content from another app's share sheet (MSGR-28.3-ANDROID) to [PendingShare].
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Starts the app lock's background/foreground clock (idempotent across activity recreations).
        AppLockController.install()
        // Open the encrypted settings off the main thread before the shell's first composition reads them.
        lifecycleScope.launch { MsgrSettingsStore.load(applicationContext) }
        // Only a fresh launch: a recreated activity must not reopen the conversation a past tap asked for.
        if (savedInstanceState == null) forwardOpenRequest(intent)
        setContent {
            // MSGR-25.3-ANDROID: the device's light/dark setting while no appearance is chosen. The manifest hands
            // uiMode changes to this activity, so a toggle recomposes here instead of recreating it.
            // MSGR-25.2-ANDROID: the Appearance setting's saved choice, followed live from msgr.db, so a pick in
            // Settings re-themes this same activity at once. Before msgr.db answers, its synchronous mirror gives the
            // first frame the saved theme; nothing ever mirrored (null) resolves as System.
            val dark = rememberResolvedDarkTheme(rememberSavedAppearance())
            SystemBarsFollowTheme(this, dark)
            MsgrTheme(dark = dark) {
                MsgrNavHost()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // MSGR-19.1-ANDROID: while this activity is resumed a received message shows the in-app banner, not a
        // notification (MessageNotifier); "resumed", not the process foreground, which lags a pause by ~700 ms.
        InAppBannerController.state.activityResumed = true
    }

    override fun onPause() {
        InAppBannerController.state.activityResumed = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forwardOpenRequest(intent)
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // "Minimize call" (MSGR-8.2-ANDROID): the call screen draws only its tiles while minimized.
        CallLaunch.setPictureInPicture(isInPictureInPictureMode)
    }

    private fun forwardOpenRequest(intent: Intent?) {
        intent?.getStringExtra(MessageNotifier.EXTRA_CONVERSATION_ID)?.let(PendingOpen::open)
        // MSGR-6.2-ANDROID: a group invite (App Link <MSGR_PUBLIC_BASE_URL>/g/<id> or msgr://g/<id>). :core's parser
        // accepts only those shapes with one safe id segment; the shell joins once it is on screen.
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.dataString?.let { GroupLinks.linkId(it, BuildConfig.MSGR_PUBLIC_BASE_URL) }?.let(PendingJoin::join)
        }
        // MSGR-28.3-ANDROID: text, a URL or one photo from another app's share sheet. PendingShare validates it and is
        // the one owner of the handoff; the shell asks which conversation once it is on screen (after any unlock). A
        // task reopened from Recents replays its base intent: a past share is not offered again.
        val fromHistory = intent != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (intent?.action == Intent.ACTION_SEND && !fromHistory) PendingShare.offer(intent, this)
        // MSGR-8.2-ANDROID: a call notification's Answer or tap opens the call screen (an unknown value opens nothing).
        // This activity is exported: Answer needs the notification's per-process token, any other sender only shows.
        // A task reopened from Recents replays its base intent (possibly a past Answer): it opens no call.
        CallLaunch
            .fromExtra(
                intent?.getStringExtra(CallLaunch.EXTRA_CALL_ACTION),
                intent?.getStringExtra(CallLaunch.EXTRA_CALL_TOKEN),
                fromHistory = fromHistory,
            )?.let(CallLaunch::request)
    }
}
