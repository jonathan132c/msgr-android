package app.msgr.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.nav.MsgrNavHost
import app.msgr.android.ui.theme.MsgrTheme
import kotlinx.coroutines.launch

/** The only launcher entry point; stays thin — it hosts the Compose shell and delegates everything else. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Open the encrypted settings off the main thread before the shell's first composition reads them.
        lifecycleScope.launch { MsgrSettingsStore.load(applicationContext) }
        setContent {
            MsgrTheme {
                MsgrNavHost()
            }
        }
    }
}
