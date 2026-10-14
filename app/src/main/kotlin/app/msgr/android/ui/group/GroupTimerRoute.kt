package app.msgr.android.ui.group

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
import app.msgr.android.ui.conversation.TimerActions
import app.msgr.android.ui.conversation.TimerMode
import app.msgr.android.ui.conversation.TimerScreen
import app.msgr.android.ui.conversation.TimerUiState
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.groups.GroupOutcome
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * MSGR-5.2-ANDROID's Timer screen for group [groupId] (MSGR-6.2-ANDROID), opened from Group info's "Disappearing
 * messages" row. A group's timer lives in its encrypted state, not on the conversation: a pick is a state PATCH
 * (GroupRuntime.setTimer, editInfo), and the stored group re-reads when it lands. Picks are enabled only when editInfo
 * admits this account; a refused or failed one shows the stored value again.
 */
@Composable
fun GroupTimerRoute(
    groupId: String,
    onBack: () -> Unit,
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("group_timer_runtime_failed") { Messaging.get(context) }
    }
    val record by remember(runtime, groupId) { runtime?.groups?.observe(groupId) ?: emptyFlow() }
        .collectAsState(initial = null)
    val stored = record?.state?.timerSeconds ?: record?.let { 0 }
    var pending by remember(groupId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(stored) { if (stored != null && stored == pending) pending = null }
    val scope = rememberCoroutineScope()
    val back = onBack
    TimerScreen(
        state = TimerUiState(pending ?: stored, TimerMode.Conversation, enabled = runtime != null && stored != null),
        actions =
        object : TimerActions {
            override fun onBack() = back()

            override fun onSelect(seconds: Int) {
                val ready = runtime ?: return
                if (seconds == (pending ?: stored)) return
                pending = seconds
                // Finishes even when the screen leaves right after the pick, like the conversation timer.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    withContext(NonCancellable) {
                        val groups = ready.groups
                        val outcome = Messaging.guarded("group_timer_failed") { groups.setTimer(groupId, seconds) }
                        if (outcome !is GroupOutcome.Patched) pending = null
                    }
                }
            }
        },
    )
}
