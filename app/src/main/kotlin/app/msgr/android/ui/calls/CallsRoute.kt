package app.msgr.android.ui.calls

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
 * instead, where the accept gate is — and so does a peer whose safety-number lookup failed (MSGR-11.45-ANDROID). The
 * tab sits inside the shell, so app lock and Block screenshots cover it. [openDao] and [safetyNumber] are test seams.
 */
// detekt LongParameterList: the tab's navigation callbacks plus defaulted test seams.
@Suppress("LongParameterList")
@Composable
fun CallsRoute(
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    onCall: (peerAci: String, video: Boolean) -> Unit = { peer, video ->
        CallLaunch.request(CallRequest.Outgoing(peer, video))
    },
    clock: () -> Long = System::currentTimeMillis,
    openDao: suspend (Context) -> MessageDao? = ::openMessageDao,
    safetyNumber: suspend (Context, String) -> Boolean? = ::safetyNumberChanged,
) {
    val context = LocalContext.current.applicationContext
    // MSGR-11.45-ANDROID: each "Try again" bumps the attempt, which re-runs the open; a failed open is its own state,
    // never the blank loading state it used to stay in forever.
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<DaoLoad>(initialValue = DaoLoad.Opening, context, attempt) {
        value = DaoLoad.Opening
        value = openDao(context)?.let(DaoLoad::Open) ?: DaoLoad.Failed
    }
    val dao = (load as? DaoLoad.Open)?.dao
    val items by remember(dao) {
        dao?.observeCallHistory(HISTORY_LIMIT)?.map(CallHistory::items) ?: emptyFlow()
    }.collectAsState(initial = null)
    val formatter = remember(clock) { ChatTimeFormatter(clock = clock) }
    val scope = rememberCoroutineScope()
    val open by rememberUpdatedState(onOpenConversation)
    val call by rememberUpdatedState(onCall)
    val changed by rememberUpdatedState(safetyNumber)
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
                        // MSGR-11.45-ANDROID: only a lookup that answered "unchanged" calls. A failed one (null) is not
                        // a "no change": like a changed number, it opens the conversation, where the accept gate is.
                        when (changed(context, peer)) {
                            false -> call(peer, video)
                            else -> open(item.conversationId)
                        }
                    }
                }

                override fun onRetry() {
                    attempt += 1
                }
            }
        }
    CallsScreen(
        items = items,
        formatter = formatter,
        actions = actions,
        modifier = modifier,
        failed = load == DaoLoad.Failed,
    )
}

/** Where the route's open of msgr.db stands (MSGR-11.45-ANDROID). */
private sealed interface DaoLoad {
    /** The open is running: the blank loading state. */
    data object Opening : DaoLoad

    /** msgr.db is open; its call history is observed. */
    data class Open(val dao: MessageDao) : DaoLoad

    /** msgr.db could not be opened: the failed state with "Try again". */
    data object Failed : DaoLoad
}

/**
 * True when [peer]'s safety number changed and is not yet accepted (MSGR-2.6-ANDROID): the same check the conversation
 * header's call buttons make. False when the runtime cannot be had — the call screen then fails on its own, as it does
 * for the header. Null when the lookup itself failed (MSGR-11.45-ANDROID: logged as calls_safety_number_failed), which
 * the callback treats like a change rather than calling.
 */
private suspend fun safetyNumberChanged(
    context: Context,
    peer: String,
): Boolean? = Messaging.guarded("calls_safety_number_failed") {
    Messaging.get(context)?.pendingKeyChange(peer) != null
}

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
