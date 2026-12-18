package app.msgr.android.ui.contact

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.db.ConversationDao
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.profile.rememberPeerScreenshotsAllowed
import app.msgr.android.ui.conversation.rememberPeerAvatar
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.calls.CallPolicy
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.RequestActionResult
import app.msgr.core.profile.ContactTitle
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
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
 *
 * MSGR-11.90-ANDROID: msgr.db's ConversationDao is opened here through [load], so an open still running, or one whose
 * row has not been read yet, is a spinner, and an open that finished without a store is an error with "Try again"
 * (re-runs [load]) — never a blank title and "Block " ([ContactProfileStatus]). Voice / Video stay disabled until
 * [safetyNumberChanged] has answered for the peer, and while its last answer failed: an unknown safety-number state
 * never allows a call.
 *
 * [load] and [safetyNumberChanged] are test seams with production defaults.
 */
// detekt LongMethod: the body is the one ContactProfileActions object over the destination's state.
// LongParameterList: one navigation callback per row the profile opens; onMessage, load and safetyNumberChanged are
// defaulted seams (MSGR-11.90-ANDROID: the latter two let a test hold or fail the open and the safety-number check).
@Suppress("LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@Composable
fun ContactProfileRoute(
    conversationId: String,
    onBack: () -> Unit,
    onOpenVerify: () -> Unit,
    onOpenTimer: () -> Unit,
    onStartCall: (peerAci: String, video: Boolean) -> Unit,
    onMessage: () -> Unit = onBack,
    load: suspend (Context) -> ConversationDao? = ::openConversations,
    safetyNumberChanged: suspend (MessagingRuntime, String) -> Boolean = { ready, peer ->
        ready.pendingKeyChange(peer) != null
    },
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("contact_runtime_failed") { Messaging.get(context) }
    }
    // "Try again" bumps the attempt, which re-runs the open below; null from a FINISHED open is the failure.
    var attempt by remember { mutableIntStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    val conversations by produceState<ConversationDao?>(initialValue = null, attempt) {
        loadFailed = false
        val opened = load(context)
        loadFailed = opened == null
        value = opened
    }
    // Wrapped, so "not read yet" (null) and "read: no such conversation" (Loaded(null)) stay apart.
    val loaded by remember(conversations, conversationId) {
        conversations?.conversation(conversationId)?.map(::LoadedConversation) ?: emptyFlow()
    }.collectAsState(initial = null)
    val conversation = loaded?.row
    val peer = conversation?.peerAci
    // Re-read after every profile or nickname write (MSGR-18.4-ANDROID: a saved nickname shows at once).
    val contact = rememberContact(peer)
    val avatar = rememberPeerAvatar(runtime, peer)
    // MSGR-33.6-ANDROID: the stored flag, live; hooks called before the early return below, so the order never changes.
    val screenshotsAllowed = rememberPeerScreenshotsAllowed(conversation?.kind, peer)
    val safetyNumberState = rememberSafetyNumberChanged(runtime, peer, conversation, safetyNumberChanged)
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

    // MSGR-33.9-ANDROID: "Require screenshot blocking" is this account's stored requirement, so a toggle made on
    // another of its devices shows here too; a toggle is store-only and queues one policy for the outbox runner.
    val screenshotsRequired by remember(runtime, peer) {
        val aci = peer
        val ready = runtime
        if (aci != null && ready != null) ready.screenshots.mine(aci) else emptyFlow()
    }.collectAsState(initial = false)

    fun screenshots(
        event: String,
        call: suspend (MessagingRuntime, String) -> Boolean,
    ) {
        val ready = runtime ?: return
        val aci = peer ?: return
        scope.launch { Messaging.guarded(event) { call(ready, aci) } }
    }

    if (loaded == null) {
        ContactProfileStatus(failed = loadFailed, onBack = onBack, onRetry = { if (loadFailed) attempt += 1 })
        return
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

            override fun onToggleScreenshots(required: Boolean) {
                screenshots("contact_screenshots_failed") { ready, aci ->
                    ready.screenshots.setRequirement(context, conversationId, aci, required)
                }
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
    val changed = safetyNumberState
    ContactProfileScreen(
        state =
        ContactProfileUiState(
            title = row?.let(ChatListFormat::displayTitle).orEmpty(),
            profileName = contact?.name,
            username = contact?.username,
            avatar = avatar,
            screenshotsAllowed = screenshotsAllowed,
            // Derived by ConversationDao from the identities table (MSGR-2.6-ANDROID): false unless the user verified.
            verified = row?.verified == true,
            timerSeconds = row?.expireTimerSeconds ?: 0,
            muted = row?.muted == true,
            blocked = row?.blocked == true,
            callsEnabled = changed != null && CallPolicy.canCall(row, changed),
            notice = if (failed) stringResource(R.string.contact_action_failed) else null,
            nickname = contact?.nickname,
            nicknamedName = contact?.nicknameIdentityName,
            nicknamePreviewTitle = contact?.titleWithoutNickname ?: ContactTitle.UNKNOWN,
            screenshotsRequired = screenshotsRequired,
        ),
        actions = actions,
    )
}

/**
 * Whether [peer]'s safety number changed and is unaccepted, asked through [check] — re-asked with the conversation
 * [row], as a key-change notice or an accept both write it. Null — no runtime yet, a check still running (the first or
 * any re-ask: each run drops the previous answer first, as produceState keeps its value across key changes), or its
 * last run failed (MSGR-11.90-ANDROID) — is unknown, and unknown disables calls.
 */
@Composable
private fun rememberSafetyNumberChanged(
    runtime: MessagingRuntime?,
    peer: String?,
    row: ConversationRow?,
    check: suspend (MessagingRuntime, String) -> Boolean,
): Boolean? {
    val changed by produceState<Boolean?>(null, runtime, peer, row) {
        value = null
        val ready = runtime ?: return@produceState
        val aci = peer ?: return@produceState
        value = Messaging.guarded("contact_safety_state_failed") { check(ready, aci) }
    }
    return changed
}

/** One emission of ConversationDao's row flow: [row] is null when msgr.db has no such conversation. */
private class LoadedConversation(val row: ConversationRow?)
