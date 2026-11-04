package app.msgr.android.ui.contact

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.ProfileDao
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.conversation.rememberPeerAvatar
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.calls.CallPolicy
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.messaging.RequestActionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The contact profile destination (MSGR-18.1-ANDROID): [ContactProfileScreen] for conversation [conversationId]'s
 * peer, under [SecureWindow] like the conversation, wired only to flows that already exist. The conversation row
 * (title, verified, timer, muted, blocked) is ConversationDao's live flow — re-read after every write, including the
 * Verify screen's switch and the Timer screen's pick, so both show on return — and the Profile name / Username rows
 * are ProfileDao's contact, re-read after every profile write. Message returns to the conversation ([onMessage]);
 * Voice / Video go to [onStartCall], disabled by the same CallPolicy as the conversation header (including an
 * unaccepted changed safety number); Disappearing messages opens [onOpenTimer]; Verify safety number opens
 * [onOpenVerify]; Mute notifications flips the row's muted flag through ConversationDao.setMuted; Block (after the
 * screen's confirmation) and Unblock run the runtime's existing ConversationActionsRuntime block flow.
 */
// detekt LongMethod: the body is the one ContactProfileActions object over the destination's state.
// LongParameterList: one navigation callback per row the profile opens; onMessage is a defaulted seam.
@Suppress("LongMethod", "LongParameterList")
@Composable
fun ContactProfileRoute(
    conversationId: String,
    onBack: () -> Unit,
    onOpenVerify: () -> Unit,
    onOpenTimer: () -> Unit,
    onStartCall: (peerAci: String, video: Boolean) -> Unit,
    onMessage: () -> Unit = onBack,
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("contact_runtime_failed") { Messaging.get(context) }
    }
    val conversations = rememberConversationDao()
    val conversation by remember(conversations, conversationId) {
        conversations?.conversation(conversationId) ?: emptyFlow()
    }.collectAsState(initial = null)
    val peer = conversation?.peerAci
    val profiles by produceState<ProfileDao?>(initialValue = null, context) { value = openProfiles(context) }
    val contact by remember(profiles, peer) {
        val dao = profiles
        if (dao != null && peer != null) dao.contactChanges(peer) else flowOf(null)
    }.collectAsState(initial = null)
    val avatar = rememberPeerAvatar(runtime, peer)
    // Re-read with the conversation row: a key-change notice or an accept both write it.
    val safetyNumberChanged by produceState(false, runtime, peer, conversation) {
        val ready = runtime
        if (ready != null && peer != null) {
            val pending = Messaging.guarded("contact_safety_state_failed") { ready.pendingKeyChange(peer) }
            value = pending != null
        }
    }
    var failed by remember(conversationId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun request(
        event: String,
        call: suspend (MessagingRuntime, String) -> RequestActionResult,
    ) {
        val ready = runtime ?: return
        val aci = peer ?: return
        failed = false
        scope.launch {
            val result = Messaging.guarded(event) { call(ready, aci) }
            failed = result !is RequestActionResult.Done
        }
    }

    // Captured under other names: inside the object below these names are its own members.
    val back = onBack
    val message = onMessage
    val startCall = onStartCall
    val openTimer = onOpenTimer
    val openVerify = onOpenVerify
    val actions =
        object : ContactProfileActions {
            override fun onBack() = back()

            override fun onMessage() = message()

            override fun onStartCall(video: Boolean) {
                peer?.let { startCall(it, video) }
            }

            override fun onOpenTimer() = openTimer()

            override fun onOpenVerify() = openVerify()

            override fun onToggleMute() {
                val dao = conversations ?: return
                val row = conversation ?: return
                scope.launch { Messaging.guarded("contact_mute_failed") { dao.setMuted(row.id, !row.muted) } }
            }

            override fun onBlock() = request("contact_block_failed") { ready, aci -> ready.actions.block(aci) }

            override fun onUnblock() = request("contact_unblock_failed") { ready, aci -> ready.actions.unblock(aci) }
        }
    val row = conversation
    ContactProfileScreen(
        state =
        ContactProfileUiState(
            title = row?.let(ChatListFormat::displayTitle).orEmpty(),
            profileName = contact?.name,
            username = contact?.username,
            avatar = avatar,
            // Derived by ConversationDao from the identities table (MSGR-2.6-ANDROID): false unless the user verified.
            verified = row?.verified == true,
            timerSeconds = row?.expireTimerSeconds ?: 0,
            muted = row?.muted == true,
            blocked = row?.blocked == true,
            callsEnabled = CallPolicy.canCall(row, safetyNumberChanged),
            notice = if (failed) stringResource(R.string.contact_action_failed) else null,
        ),
        actions = actions,
    )
}

/** msgr.db's [ProfileDao], opened off the main thread; null while it opens or when it cannot be opened (logged). */
private suspend fun openProfiles(context: Context): ProfileDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).profiles }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "contact_db_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.contact"
