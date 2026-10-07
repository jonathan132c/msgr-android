package app.msgr.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.msgr.android.ui.nav.MsgrNavHost
import app.msgr.android.ui.theme.MsgrTheme

/** The only launcher entry point; stays thin — it hosts the Compose shell and delegates everything else. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MsgrTheme {
                MsgrNavHost()
            }
        }
    }
}
