package app.msgr.android.ui.group

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import app.msgr.android.profile.rememberScreenshotFlags
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.theme.LocalScreenshotFlags
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.groups.GroupOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/**
 * New group (MSGR-6.2-ANDROID): [CreateGroupScreen] over this device's direct conversations (accepted chats only, not
 * message requests) and GroupRuntime.create. A created group opens its conversation through [onCreated]; a failure
 * keeps the screen with "The group could not be created".
 */
@Composable
fun CreateGroupRoute(
    onBack: () -> Unit,
    onCreated: (groupId: String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("create_group_runtime_failed") { Messaging.get(context) }
    }
    val dao = rememberConversationDao()
    val rows by remember(dao) { dao?.conversations ?: emptyFlow() }.collectAsState(initial = null)
    val candidates =
        remember(rows) {
            rows.orEmpty()
                .filter { it.kind == ConversationKind.Direct && !it.request && it.peerAci != null }
                .map { GroupCandidate(checkNotNull(it.peerAci), ChatListFormat.displayTitle(it)) }
                .sortedBy { it.name.lowercase() }
        }
    // Not saveable: the name and the picked people stay out of the instance-state bundle.
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val back = onBack
    val setName: (String) -> Unit = { name = it }
    // MSGR-33.6-ANDROID: the picker's person tiles carry the warning dot for people whose flag opened to true.
    CompositionLocalProvider(LocalScreenshotFlags provides rememberScreenshotFlags()) {
        CreateGroupScreen(
            ui = CreateGroupUi(candidates, picked, name, busy, failed),
            actions =
            object : CreateGroupActions {
                override fun onBack() = back()

                override fun onNameChange(name: String) = setName(name)

                override fun onToggle(aci: String) {
                    picked = if (aci in picked) picked - aci else picked + aci
                }

                override fun onCreate() {
                    val ready = runtime ?: return
                    busy = true
                    failed = false
                    // Main.immediate: navigation after the create must happen on the main thread.
                    scope.launch(Dispatchers.Main.immediate) {
                        val outcome =
                            Messaging.guarded("create_group_failed") { ready.groups.create(name, "", picked.toList()) }
                        busy = false
                        if (outcome is GroupOutcome.Created) onCreated(outcome.groupId) else failed = true
                    }
                }
            },
        )
    }
}
