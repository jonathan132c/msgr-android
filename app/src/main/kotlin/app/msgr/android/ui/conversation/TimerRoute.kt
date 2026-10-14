package app.msgr.android.ui.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.nav.rememberPrivacySettings
import app.msgr.android.ui.registration.SecureWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Timer screen for conversation [conversationId] (MSGR-5.2-ANDROID), opened from the header's "Disappears after …"
 * subtitle, under [SecureWindow] like the conversation behind it. It shows the conversation's timer from msgr.db (the
 * ConversationDao Flow, so the header reads the same value when Back returns there) and a pick goes through
 * [app.msgr.android.messaging.DisappearingRuntime.setTimer]: the timer changes, the "You set …" row is stored and one
 * timerUpdate is queued for the peer. The pick shows at once and stays until the stored value catches up; until the
 * stored value first arrives (or for good when msgr.db is unavailable) no option is selected and none can be picked.
 */
@Composable
fun TimerRoute(
    conversationId: String,
    onBack: () -> Unit,
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("timer_runtime_failed") { Messaging.get(context) }
    }
    val dao = rememberConversationDao()
    val conversation by remember(dao, conversationId) {
        dao?.conversation(conversationId) ?: emptyFlow()
    }.collectAsState(initial = null)
    val stored = conversation?.expireTimerSeconds
    var pending by remember(conversationId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(stored) { if (stored != null && stored == pending) pending = null }
    val scope = rememberCoroutineScope()
    val back = onBack
    // Nothing is drawn as selected until the stored timer is known (MSGR-11.26-ANDROID): never a false "Off".
    TimerScreen(
        state =
        TimerUiState(pending ?: stored, TimerMode.Conversation, enabled = runtime != null && stored != null),
        actions =
        object : TimerActions {
            override fun onBack() = back()

            override fun onSelect(seconds: Int) {
                val ready = runtime
                val row = conversation
                if (ready == null || row == null || seconds == (pending ?: stored)) return
                pending = seconds
                scope.launchToCompletion {
                    val changed =
                        Messaging.guarded("timer_change_failed") {
                            ready.disappearing.setTimer(context, row, seconds)
                        }
                    // Refused or failed: nothing will catch up, so the stored value shows again.
                    if (changed == null) pending = null
                }
            }
        },
    )
}

/**
 * The same screen from Privacy's "Default timer for new chats" row (MSGR-5.2-ANDROID): it reads and writes
 * default_timer_s through msgr.db's Settings, which seeds the timer of every conversation created afterwards.
 */
@Composable
fun DefaultTimerRoute(onBack: () -> Unit) {
    val settings = rememberPrivacySettings()
    val stored by remember(settings) { settings?.defaultTimerSeconds ?: emptyFlow() }
        .collectAsState(initial = null as Long?)
    var pending by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(stored) { if (stored != null && stored?.toInt() == pending) pending = null }
    val scope = rememberCoroutineScope()
    val back = onBack
    TimerScreen(
        state = TimerUiState(pending ?: stored?.toInt(), TimerMode.Default, enabled = stored != null),
        actions =
        object : TimerActions {
            override fun onBack() = back()

            override fun onSelect(seconds: Int) {
                val target = settings ?: return
                pending = seconds
                scope.launchToCompletion {
                    val written =
                        Messaging.guarded("default_timer_write_failed") {
                            target.setDefaultTimerSeconds(seconds.toLong())
                        }
                    if (written == null) pending = null
                }
            }
        },
    )
}

/**
 * Starts [block] at once and lets it finish even when the screen leaves (Back right after a pick), so a picked timer
 * is never lost to the screen's scope being cancelled mid-write.
 */
private fun CoroutineScope.launchToCompletion(block: suspend () -> Unit) {
    launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { block() } }
}
