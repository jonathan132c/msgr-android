package app.msgr.android.ui.contact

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
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.conversation.rememberPeerAvatar
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.calls.CallPolicy
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.messaging.RequestActionResult
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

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
    // Re-read after every profile or nickname write (MSGR-18.4-ANDROID: a saved nickname shows at once).
    val contact = rememberContact(peer)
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

    // MSGR-18.4-ANDROID: a nickname save or remove is local first (msgr.db retitles the chat and the contact flow
    // re-reads), then a sync to own devices; the screen follows the stored value, so nothing else is set here.
    fun nickname(
        event: String,
        call: suspend (MessagingRuntime, String) -> Boolean,
    ) {
        val ready = runtime ?: return
        val aci = peer ?: return
        scope.launch { Messaging.guarded(event) { call(ready, aci) } }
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

            override fun onSaveNickname(text: String) = nickname("nickname_save_failed") { ready, aci ->
                ready.saveNickname(aci, text)
            }

            override fun onRemoveNickname() = nickname("nickname_remove_failed") { ready, aci ->
                ready.removeNickname(aci)
            }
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
            nickname = contact?.nickname,
            nicknamedName = contact?.titleWithoutNickname.orEmpty(),
        ),
        actions = actions,
    )
}
