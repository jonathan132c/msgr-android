package app.msgr.android.ui.chatlist

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ChatListTyping
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.TypingLabel
import app.msgr.core.messaging.TypingScope
import app.msgr.core.settings.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext

/**
 * The process-wide messaging runtime, built (or reused) off the main thread for [context]; null until built, or with
 * no credential (a failure is logged as `note_to_self_seed_failed`: building it seeds Note to Self, MSGR-3.20-ANDROID).
 */
@Composable
internal fun rememberMessagingRuntime(context: Context): MessagingRuntime? {
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("note_to_self_seed_failed") { Messaging.get(context) }
    }
    return runtime
}

/**
 * The shared typing map as the UI sees it (MSGR-22.1-ANDROID): who types where, re-read on every typing change
 * ([Messaging.typingVersion]) and once more when the soonest entry runs out — one wait, on the map's own clock, so an
 * expired entry disappears on time with nothing polling. The chat list and the conversation screen both read this.
 */
@Composable
internal fun rememberTypingSnapshot(runtime: MessagingRuntime?): Map<TypingScope, List<String>> {
    val version by Messaging.typingVersion.collectAsState()
    var expiries by remember { mutableIntStateOf(0) }
    val state = runtime?.typing
    val snapshot = remember(state, version, expiries) { state?.snapshot().orEmpty() }
    LaunchedEffect(state, version, expiries) {
        val wait = state?.untilNextExpiry() ?: return@LaunchedEffect
        delay(wait)
        expiries++
    }
    return snapshot
}

/**
 * Privacy's typing_indicators switch (MSGR-3.8-ANDROID), followed from msgr.db's settings table so a change re-renders
 * the list at once. False until the first read: nothing shows typing before the switch is known.
 */
@Composable
internal fun rememberTypingIndicatorsOn(): Boolean {
    val context = LocalContext.current.applicationContext
    val settings by produceState<Settings?>(initialValue = null, context) {
        value =
            Messaging.guarded("chat_list_typing_setting_failed") {
                withContext(MsgrDb.dispatcher) { MsgrDb.get(context).privacy }
            }
    }
    val on by remember(settings) { settings?.typingIndicators ?: emptyFlow() }.collectAsState(initial = false)
    return on
}

/**
 * The rows of [rows] that show typing now, by row id: the shared map gated by the switch and each row's blocked /
 * muted / request flags, labelled by :core's [ChatListTyping]. Group members are named by their direct chats' titles.
 */
@Composable
internal fun rememberChatListTyping(
    runtime: MessagingRuntime?,
    rows: List<ConversationRow>?,
): Map<String, TypingLabel> {
    val snapshot = rememberTypingSnapshot(runtime)
    val indicatorsOn = rememberTypingIndicatorsOn()
    return remember(snapshot, indicatorsOn, rows) {
        val all = rows.orEmpty()
        val titles =
            all
                .filter { it.kind == ConversationKind.Direct }
                .mapNotNull { row -> row.peerAci?.let { aci -> row.title?.let { aci to it } } }
                .toMap()
        ChatListTyping.labels(all, snapshot, indicatorsOn, titles::get)
    }
}
