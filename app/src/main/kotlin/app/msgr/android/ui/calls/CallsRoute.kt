package app.msgr.android.ui.calls

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.calls.CallLaunch
import app.msgr.android.calls.CallRequest
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.core.calls.CallHistory
import app.msgr.core.calls.CallHistoryItem
import app.msgr.core.chatlist.ChatTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Calls tab (MSGR-8.7-ANDROID): [CallsScreen] over msgr.db's call rows ([MessageDao.observeCallHistory], re-read
 * after every write, so a call that just ended appears and a contact's new name retitles its rows). A row opens its
 * conversation ([onOpenConversation]); a callback goes through [onCall] — by default [CallLaunch], exactly like the
 * conversation header, so the call screen asks for the microphone (and camera) and the one process-wide CallRuntime
 * places the call. A peer whose changed safety number is not yet accepted is not called: its conversation opens
 * instead, where the accept gate is. The tab sits inside the shell, so app lock and Block screenshots cover it.
 */
@Composable
fun CallsRoute(
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    onCall: (peerAci: String, video: Boolean) -> Unit = { peer, video ->
        CallLaunch.request(CallRequest.Outgoing(peer, video))
    },
    clock: () -> Long = System::currentTimeMillis,
) {
    val context = LocalContext.current.applicationContext
    val dao by produceState<MessageDao?>(initialValue = null, context) { value = openMessageDao(context) }
    val items by remember(dao) {
        dao?.observeCallHistory(HISTORY_LIMIT)?.map(CallHistory::items) ?: emptyFlow()
    }.collectAsState(initial = null)
    val formatter = remember(clock) { ChatTimeFormatter(clock = clock) }
    val scope = rememberCoroutineScope()
    val open by rememberUpdatedState(onOpenConversation)
    val call by rememberUpdatedState(onCall)
    val actions =
        remember(scope) {
            object : CallsActions {
                override fun onOpen(item: CallHistoryItem) = open(item.conversationId)

                override fun onCall(
                    item: CallHistoryItem,
                    video: Boolean,
                ) {
                    val peer = item.peerAci?.takeIf { item.canCall } ?: return
                    // Main.immediate: the navigation that follows must run on the main thread.
                    scope.launch(Dispatchers.Main.immediate) {
                        if (safetyNumberChanged(context, peer)) open(item.conversationId) else call(peer, video)
                    }
                }
            }
        }
    CallsScreen(items = items, formatter = formatter, actions = actions, modifier = modifier)
}

/**
 * True when [peer]'s safety number changed and is not yet accepted (MSGR-2.6-ANDROID): the same check the conversation
 * header's call buttons make. False when the runtime cannot be had — the call screen then fails on its own, as it does
 * for the header.
 */
private suspend fun safetyNumberChanged(
    context: Context,
    peer: String,
): Boolean = Messaging.guarded("calls_safety_number_failed") {
    Messaging.get(context)?.pendingKeyChange(peer) != null
} == true

private suspend fun openMessageDao(context: Context): MessageDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).messages }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "calls_db_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.calls"

/** The most history rows the tab reads at once: one bounded re-read per write, like the conversation's window. */
internal const val HISTORY_LIMIT = 200
