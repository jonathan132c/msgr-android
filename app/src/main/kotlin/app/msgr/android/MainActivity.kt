package app.msgr.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.notify.PendingOpen
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.group.PendingJoin
import app.msgr.android.ui.nav.MsgrNavHost
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.groups.GroupLinks
import kotlinx.coroutines.launch

/**
 * The only launcher entry point; stays thin — it hosts the Compose shell and delegates everything else. A
 * FragmentActivity (still a ComponentActivity, so setContent and edge-to-edge are unchanged) because the app lock's
 * BiometricPrompt hosts on one (MSGR-3.8-ANDROID). A tapped message notification (MSGR-3.7-ANDROID) arrives as an
 * extra, handed to [PendingOpen] for the shell to act on; a group invite link (MSGR-6.2-ANDROID) is handed to
 * [PendingJoin] the same way.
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
            MsgrTheme {
                MsgrNavHost()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forwardOpenRequest(intent)
    }

    private fun forwardOpenRequest(intent: Intent?) {
        intent?.getStringExtra(MessageNotifier.EXTRA_CONVERSATION_ID)?.let(PendingOpen::open)
        // MSGR-6.2-ANDROID: a group invite (App Link <MSGR_PUBLIC_BASE_URL>/g/<id> or msgr://g/<id>). :core's parser
        // accepts only those shapes with one safe id segment; the shell joins once it is on screen.
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.dataString?.let { GroupLinks.linkId(it, BuildConfig.MSGR_PUBLIC_BASE_URL) }?.let(PendingJoin::join)
        }
    }
}
