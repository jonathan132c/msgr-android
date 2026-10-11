package app.msgr.android

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.nav.MsgrNavHost
import app.msgr.android.ui.theme.MsgrTheme
import kotlinx.coroutines.launch

/**
 * The only launcher entry point; stays thin — it hosts the Compose shell and delegates everything else. A
 * FragmentActivity (still a ComponentActivity, so setContent and edge-to-edge are unchanged) because the app lock's
 * BiometricPrompt hosts on one (MSGR-3.8-ANDROID).
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Starts the app lock's background/foreground clock (idempotent across activity recreations).
        AppLockController.install()
        // Open the encrypted settings off the main thread before the shell's first composition reads them.
        lifecycleScope.launch { MsgrSettingsStore.load(applicationContext) }
        setContent {
            MsgrTheme {
                MsgrNavHost()
            }
        }
    }
}
