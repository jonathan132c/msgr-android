package app.msgr.android.ui.appearance

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.nav.openSettings
import app.msgr.android.ui.theme.Appearance
import app.msgr.android.ui.theme.savedAppearance
import app.msgr.android.ui.theme.toSetting
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Appearance over msgr.db's settings table (MSGR-25.2-ANDROID). Shows the stored choice (System when none
 * is saved — fresh and upgraded installs alike) and stores a pick through [app.msgr.core.settings.Settings]; the write
 * re-themes the app at once because MainActivity follows the same row. The pick shows as selected while it is written
 * and is dropped again if the write fails. If msgr.db cannot be opened the screen shows System selected — what
 * MainActivity's `savedAppearance(null)` themes the app as — instead of an endless nothing-selected loading state, with
 * every row disabled, since no pick could be stored (MSGR-11.199-ANDROID: they used to look tappable while a tap did
 * nothing). [open] is the msgr.db open seam (a test passes a failing one).
 */
@Composable
fun AppearanceRoute(
    onBack: () -> Unit,
    open: suspend (Context) -> Settings? = ::openSettings,
) {
    val context = LocalContext.current.applicationContext
    val load by produceState<AppearanceLoad>(initialValue = AppearanceLoad.Opening, context) {
        val settings = open(context)
        savedAppearance(settings).collect { value = AppearanceLoad.Read(settings, it) }
    }
    val settings = (load as? AppearanceLoad.Read)?.settings
    val stored = load.shown
    var pending by remember { mutableStateOf<Appearance?>(null) }
    LaunchedEffect(stored) { if (stored != null && stored == pending) pending = null }
    val scope = rememberCoroutineScope()
    AppearanceScreen(
        selected = if (stored == null) null else pending ?: stored,
        enabled = settings != null,
        onSelect = { choice ->
            // The rows are disabled while settings is null; this guard only keeps the write total.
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

/** Where the route's read of msgr.db stands; [shown] is the choice drawn selected (null: still opening). */
private sealed interface AppearanceLoad {
    val shown: Appearance?

    /** msgr.db is still opening: rows disabled, nothing selected. */
    data object Opening : AppearanceLoad {
        override val shown: Appearance? = null
    }

    /**
     * The stored choice, read from [settings]. After a failed open [settings] is null and the binding reads System —
     * what the app is themed as — and no pick can be stored, so the rows are drawn disabled.
     */
    data class Read(
        val settings: Settings?,
        override val shown: Appearance,
    ) : AppearanceLoad
}
