package app.msgr.android.ui.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.nav.rememberPrivacySettings
import app.msgr.android.ui.theme.Appearance
import app.msgr.android.ui.theme.savedAppearance
import app.msgr.android.ui.theme.toSetting
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Appearance over msgr.db's settings table (MSGR-25.2-ANDROID). Shows the stored choice (System when none
 * is saved — fresh and upgraded installs alike) and stores a pick through [app.msgr.core.settings.Settings]; the write
 * re-themes the app at once because MainActivity follows the same row. The pick shows as selected while it is written
 * and is dropped again if the write fails.
 */
@Composable
fun AppearanceRoute(onBack: () -> Unit) {
    val settings = rememberPrivacySettings()
    val stored by remember(settings) { settings?.let(::savedAppearance) ?: emptyFlow() }
        .collectAsState(initial = null as Appearance?)
    var pending by remember { mutableStateOf<Appearance?>(null) }
    LaunchedEffect(stored) { if (stored != null && stored == pending) pending = null }
    val scope = rememberCoroutineScope()
    AppearanceScreen(
        selected = if (stored == null) null else pending ?: stored,
        onSelect = { choice ->
            val target = settings ?: return@AppearanceScreen
            pending = choice
            // Started at once and finished even if Back leaves the screen mid-write, so a pick is never lost.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    val written =
                        Messaging.guarded("appearance_write_failed") { target.setAppearance(choice.toSetting()) }
                    if (written == null) pending = null
                }
            }
        },
        onBack = onBack,
    )
}
