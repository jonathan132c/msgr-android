package app.msgr.android.ui.conversation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.msgr.android.db.ConversationExtras
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.notify.MessageSounds
import app.msgr.android.profile.rememberPeerScreenshotsAllowed
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.chatlist.rememberTypingSnapshot
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.share.ReceiveShare
import app.msgr.core.calls.CallPolicy
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Quote
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.MemberRowState
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.PinnedBannerModel
import app.msgr.core.messaging.TypingScope
import app.msgr.core.previews.PreviewDraft
import app.msgr.core.previews.PreviewFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The conversation destination (MSGR-3.6-ANDROID): [ConversationScreen] over msgr.db (the conversation row and its
 * messages, re-read after every write) and the messaging runtime (send, retry, typing, read receipts), under
 * [SecureWindow] — no screenshots of a conversation. While [lifecycle] is RESUMED the conversation counts as on
 * screen: what arrives is read at once, and what was unread is marked read (with a read receipt when allowed).
 *
 * Safety numbers (MSGR-2.6-ANDROID): a direct conversation's header avatar and name open the contact profile
 * ([onOpenContactProfile], MSGR-18.1-ANDROID), where Verify safety number lives; the accept gate's link still opens
 * [onOpenSafetyNumber]; while the peer's key changed
 * unaccepted the composer is replaced by the accept gate and sending is refused here as well as in the runtime. The
 * header's timer subtitle opens [onOpenTimer] (MSGR-5.2-ANDROID); the subtitle re-reads the conversation row, so a
 * timer picked there shows on return.
 *
 * Reactions, edits, pins and message requests (MSGR-5.6-ANDROID) run through [MessageActionsController]: the
 * conversation's reactions and pins are re-read with its messages ([MessageDao.observeExtras]).
 *
 * The header's "Voice call" / "Video call" (MSGR-8.2-ANDROID) hand the peer to [onStartCall].
 */
// flatMapLatest is the window's switch to a wider query; it is stable in practice but still marked experimental.
// detekt LongParameterList: the destination's wiring; format and clock are defaulted test seams.
// LongMethod: the body is one ConversationActions object literal over the destination's state (1:1 and,
// MSGR-6.2-ANDROID, group); its attachment and MSGR-5.6 halves already live in AttachmentController and
// MessageActionsController.
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun ConversationRoute(
    conversationId: String,
    lifecycle: Lifecycle,
    onBack: () -> Unit,
    onOpenSafetyNumber: () -> Unit = {},
    onOpenContactProfile: () -> Unit = {},
    onOpenTimer: () -> Unit = {},
    onOpenGroupInfo: () -> Unit = {},
    onOpenGroupTimer: () -> Unit = {},
    onStartCall: (peerAci: String, video: Boolean) -> Unit = { _, _ -> },
    onOpenCamera: () -> Unit = {},
    format: ConversationFormat = remember { ConversationFormat() },
    clock: () -> Long = System::currentTimeMillis,
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("conversation_runtime_failed") { Messaging.get(context) }
    }
    val conversationDao = rememberConversationDao()
    val messageDao = rememberMessageDao()
    val conversation by remember(conversationDao, conversationId) {
        conversationDao?.conversation(conversationId) ?: emptyFlow()
    }.collectAsState(initial = null)
    // A bounded window of the newest messages (MSGR-11.18-ANDROID), widened a page at a time as the user scrolls back.
    val window = remember(conversationId) { MutableStateFlow(MESSAGE_PAGE) }
    // Each page is paired with the window it was queried with, so a widened window whose rows have not landed yet
    // never reads as a short (complete) history (MSGR-34.1-ANDROID).
    val messagePage by remember(messageDao, conversationId) {
        messageDao?.let { dao ->
            window.flatMapLatest { size -> dao.observeMessages(conversationId, size).map { size to it } }
        } ?: emptyFlow()
    }.collectAsState(initial = MESSAGE_PAGE to emptyList())
    val (queriedWindow, messages) = messagePage
    val extras by remember(messageDao, conversationId) {
        messageDao?.let { dao -> window.flatMapLatest { dao.observeExtras(conversationId, it) } } ?: emptyFlow()
    }.collectAsState(initial = ConversationExtras())
    // MSGR-33.9-ANDROID: locked on this phone (screenshot blocking required, screenshots allowed): the screen draws the
    // header and a card, the route feeds it no rows, and the chat never counts as on screen — so no read receipt is
    // sent and no disappearing-message countdown starts for content the user cannot see.
    val screenshot = rememberScreenshotChat(conversation)
    val unlocked = screenshot.lock == null
    val resumed = rememberResumed(lifecycle, conversationId, unlocked)
    val peerTyping = rememberPeerTyping(runtime, conversation?.peerAci)
    var composer by remember(conversationId) { mutableStateOf(ComposerState()) }
    val scope = rememberCoroutineScope()
    CloseRemovedConversation(conversationId, conversation != null, onBack)
    val back = onBack
    val openSafetyNumber = onOpenSafetyNumber
    val openContactProfile = onOpenContactProfile
    val openTimer = onOpenTimer
    val startCall = onStartCall
    val openCamera = onOpenCamera
    // Bumped after an accept, so the gate re-reads at once rather than on the next message.
    var identityVersion by remember(conversationId) { mutableIntStateOf(0) }
    val peerAci = conversation?.peerAci
    // Re-read whenever a message or the conversation changes: the change notice arriving is what raises the gate. The
    // flagged key is captured HERE, with the gate (MSGR-11.23-ANDROID), so Accept names the key the user was shown.
    val gate by produceState(SafetyGate.CLEAR, runtime, peerAci, messages, conversation, identityVersion) {
        val ready = runtime
        value = if (ready != null && peerAci != null) {
            Messaging.guarded("safety_number_state_failed") { safetyGate(ready, peerAci) } ?: SafetyGate.CLEAR
        } else {
            SafetyGate.CLEAR
        }
    }
    val safetyNumberChanged = gate.changed
    // MSGR-2.14-ANDROID: the header's picture; opening the conversation refetches a due profile.
    val peerAvatar = rememberPeerAvatar(runtime, peerAci)
    // MSGR-33.6-ANDROID: the header's warning dot follows the peer's stored flag; a group or Note to Self has none.
    val peerScreenshotsAllowed = rememberPeerScreenshotsAllowed(conversation?.kind, peerAci)
    val attachments = rememberAttachmentController({ runtime }, { conversation })
    // MSGR-6.2-ANDROID: a group conversation's composer mode and "@" candidates, named by contact titles.
    val names = rememberContactTitles()
    val group = rememberGroupConversation(runtime, conversation, names::get)
    val openGroupInfo = onOpenGroupInfo
    val openGroupTimer = onOpenGroupTimer
    val messageActions = rememberMessageActionsController({ runtime }, { conversation }, clock)
    // MSGR-5.12-ANDROID: the draft's link preview, offered only while Privacy's "Link previews" is on, in a 1:1 chat.
    val previews = rememberPreviewController(runtime, conversation, conversationId)
    val previewDraft by previews.draft.collectAsState()
    // MSGR-29.1-ANDROID: this conversation's chat background, from msgr.db, and the photo picker that changes it.
    val background = rememberChatBackground(conversationId, clock)
    val banner =
        PinnedBannerModel.of(
            extras.pins,
            { id -> extras.pinnedRows.firstOrNull { it.id == id } },
            messageActions.bannerMessageId,
        )

    // On screen and something new (or unread) arrived: mark it read, sending the read receipt the setting allows.
    // Keyed on the request flag too: Accepting a request (MSGR-5.6-ANDROID) is when its messages may be read.
    LaunchedEffect(runtime, conversation?.unreadCount, conversation?.request, resumed, unlocked) {
        val row = conversation ?: return@LaunchedEffect
        val ready = runtime ?: return@LaunchedEffect
        if (resumed && unlocked && row.unreadCount > 0) markOnScreen(ready, row)
    }

    // MSGR-33.9-ANDROID: opening a direct chat re-evaluates this phone's lock state for it (sent only when it changed).
    LaunchedEffect(runtime, peerAci, conversation?.kind) {
        val ready = runtime ?: return@LaunchedEffect
        val peer = peerAci ?: return@LaunchedEffect
        if (conversation?.kind == ConversationKind.Direct) ready.screenshots.evaluate(peer)
    }

    // MSGR-5.8-ANDROID: the open photo follows its message in msgr.db — re-read on every write, and once the runtime is
    // up — so the viewer shows its download state and closes when the message is deleted or expires, inside the loaded
    // window or not.
    SyncOpenImage(attachments.viewer, messageDao, runtime)

    val actions =
        object : ConversationActions {
            override fun onBack() = back()

            // MSGR-8.2-ANDROID: the call screen asks for the microphone (and camera) and places the call.
            override fun onStartCall(video: Boolean) {
                conversation?.peerAci?.let { peer -> startCall(peer, video) }
            }

            override fun onComposerChange(text: String) {
                composer = composer.copy(text = text)
                previews.onDraftChanged(previewBody(composer, text))
                val row = conversation ?: return
                runtime?.onComposerChanged(row, text)
            }

            override fun onSend() {
                val row = conversation
                // Nor while the peer's safety number changed unaccepted (MSGR-2.6-ANDROID).
                val ready = runtime?.takeUnless { safetyNumberChanged }
                val body = composer.text.trim()
                // Before the runtime or the row has loaded there is nothing to send with; the text stays put.
                if (row == null || ready == null || body.isEmpty()) return
                // MSGR-5.6-ANDROID: Send while editing saves the edit instead of sending a new message.
                // MSGR-5.12-ANDROID: whatever preview is Loaded for this body goes with it; anything else sends text
                // only — Send never waits on a preview. An edit or a group send carries none.
                val preview = previews.takeForSend(previewBody(composer, body))
                // MSGR-20.1-ANDROID: the outgoing tone, once per text handed to the outbox — never for an edit's save.
                MessageSounds.get(context).sentText(body, editing = composer.editing != null)
                composer.editing?.let { target ->
                    composer = ComposerState()
                    messageActions.saveEdit(target, body)
                    return
                }
                val draft = composer
                composer = ComposerState()
                // MSGR-6.2-ANDROID: a group message is a sender-key send carrying the mentions still in the text.
                if (row.kind == ConversationKind.Group) {
                    ready.onGroupComposerSent(row)
                    scope.sendToGroup(ready, row.id, body, group.mentions(draft, body))
                } else {
                    val quote = draft.replyTo?.let { Quote(it.sentAt, it.senderAci, it.body.orEmpty()) }
                    scope.launch {
                        Messaging.guarded("send_failed") { ready.send(context, row, body, quote, preview) }
                    }
                }
            }

            override fun onReply(message: MessageRow) {
                messageActions.dismiss()
                composer = composer.copy(replyTo = message, editing = null)
            }

            override fun onCancelReply() {
                composer = composer.copy(replyTo = null)
            }

            override fun onRetry(message: MessageRow) {
                val ready = runtime ?: return
                scope.launch { Messaging.guarded("retry_failed") { ready.retry(context, message.id) } }
            }

            // MSGR-5.4-ANDROID: attachments, voice notes and view-once, all in the AttachmentController.
            override fun onAddAttachment() = attachments.toggleMenu()

            // MSGR-31.21-ANDROID: the shared camera; its review sends to this conversation only.
            override fun onOpenCamera() = openCamera()

            override fun onPickMedia() = attachments.pickMedia()

            override fun onPickVideo() = attachments.pickVideo()

            override fun onPickFile() = attachments.pickFile()

            override fun onToggleViewOnce(viewOnce: Boolean) = attachments.toggleViewOnce(viewOnce)

            override fun onSendPicked() = attachments.sendPicked()

            override fun onCancelPicked() = attachments.cancelPicked()

            override fun onVoiceStart() = attachments.voiceStart()

            override fun onVoiceRelease() = attachments.voiceRelease()

            override fun onVoiceCancel() = attachments.voiceCancel()

            override fun onTogglePlay(message: MessageRow) = attachments.togglePlay(message)

            override fun onCycleSpeed() = attachments.cycleSpeed()

            override fun onOpenViewOnce(message: MessageRow) = attachments.openViewOnce(message)

            override fun onCloseViewOnce() = attachments.closeViewOnce()

            // MSGR-5.8-ANDROID: the zoomable viewer of a normal photo.
            override fun onOpenImage(
                message: MessageRow,
                index: Int,
            ) = attachments.viewer.open(message, index)

            override fun onCloseImage() = attachments.viewer.close()

            override fun onRetryImage() = attachments.viewer.retry()

            override fun onReachedOldest() {
                // A full window may have older rows behind it; a short one is the whole history.
                if (messages.size >= window.value) window.update { it + MESSAGE_PAGE }
            }

            override fun onOpenSafetyNumber() = openSafetyNumber()

            override fun onOpenContactProfile() = openContactProfile()

            // MSGR-5.6-ANDROID: reactions, edits, pins and message requests, all in the MessageActionsController.
            override fun onMessageMenu(message: MessageRow) = messageActions.open(message, extras)

            override fun onDismissMenu() = messageActions.dismiss()

            override fun onReact(
                message: MessageRow,
                emoji: String?,
            ) = messageActions.react(message, emoji)

            override fun onOpenEmojiPicker() = messageActions.openPicker()

            override fun onEdit(message: MessageRow) {
                messageActions.dismiss()
                composer = ComposerState(text = message.body.orEmpty(), editing = message)
                // An edit carries no preview: the draft's preview (and any loaded thumbnail) goes.
                previews.takeForSend("")
            }

            override fun onCancelEdit() {
                composer = ComposerState()
                previews.onDraftChanged("")
            }

            override fun onGeneratePreview() = previews.generate()

            override fun onRemovePreview() = previews.remove()

            override fun onChangeChatBackground() = background.change()

            override fun onRemoveChatBackground() = background.remove()

            // MSGR-33.9-ANDROID: the lock card's button switches Block screenshots on, which unlocks this chat at once.
            override fun onTurnOnBlockScreenshots() = screenshot.turnOn()

            override fun onPin(
                message: MessageRow,
                unpin: Boolean,
            ) = messageActions.pin(message, unpin)

            override fun onCopy(message: MessageRow) = messageActions.copy(message)

            override fun onPinnedBannerTap() = messageActions.bannerTap(banner)

            override fun onAcceptRequest() = messageActions.accept()

            override fun onBlockRequest() = messageActions.block()

            override fun onReportRequest() = messageActions.report()

            override fun onOpenTimer() = if (group != null) openGroupTimer() else openTimer()

            override fun onOpenGroupInfo() = openGroupInfo()

            override fun onMention(member: MemberRowState) {
                composer = composer.withMention(member)
            }

            override fun onAcceptSafetyNumber() {
                val ready = runtime
                val peer = peerAci
                // The key captured when the gate was raised — not re-read at tap time — so a key that changed yet
                // again in between is refused by acceptIdentity rather than silently accepted (MSGR-11.23-ANDROID).
                val shownKey = gate.key
                if (ready == null || peer == null || shownKey == null) return
                scope.launch {
                    Messaging.guarded("accept_safety_number_failed") { ready.acceptNewSafetyNumber(peer, shownKey) }
                    // Accepted or refused, re-read: a refusal raises the gate again over the newer key.
                    identityVersion++
                }
            }
        }
    // MSGR-28.3-ANDROID: content shared from another app arrives in this composer (a photo in the preview sheet); the
    // user still taps Send, so every gate above and the normal encrypted send apply.
    ReceiveShare(conversationId, resumed, onText = actions::onComposerChange, onImage = attachments::onSharedImage)
    ConversationScreen(
        state =
        uiState(conversation, messages, runtime?.selfAci.orEmpty(), peerTyping, safetyNumberChanged).copy(
            voice = attachments.voice,
            viewOnceOpen = attachments.viewOnceOpen,
            imageOpen = attachments.viewer.open,
            images = attachments.images,
            gifs = attachments.gifs,
            videos = runtime?.attachments?.store?.takeIf { resumed },
            group = group,
            pinned = banner?.let(PinnedBanner::of),
            requestState = requestState(conversation, messageActions.reported),
            reactions = extras.reactions,
            menu = messageActions.menu,
            scrollTo = messageActions.scrollTo,
            notice = messageActions.notice,
            // MSGR-8.7-ANDROID: the one call policy, shared with the Calls tab's callback buttons.
            callsEnabled = CallPolicy.canCall(conversation, safetyNumberChanged),
            peerAvatar = peerAvatar,
            peerScreenshotsAllowed = peerScreenshotsAllowed,
            chatBackground = background.image,
            // The same test onReachedOldest uses: a full window may have older rows behind it (MSGR-34.1-ANDROID).
            olderMessagesMayExist = messages.size >= queriedWindow,
        ).withScreenshots(screenshot),
        composer =
        composer.copy(
            attachMenuOpen = attachments.menuOpen,
            picked = attachments.picked,
            sendingPhoto = attachments.sendingPhoto,
            showsSendingPhoto = attachments.showsSendingPhoto,
            recording = attachments.recording,
            linkPreview = previewDraft,
        ),
        actions = actions,
        format = format,
    )
}

/**
 * The accept gate's state (MSGR-11.23-ANDROID): whether the peer's key changed unaccepted, and the key on record
 * when that was read — what Accept names. Equal by content, so an unchanged re-read does not recompose; never
 * prints the key.
 */
private class SafetyGate(
    val changed: Boolean,
    val key: ByteArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (other !is SafetyGate) return false
        return changed == other.changed && key.contentEquals(other.key)
    }

    override fun hashCode(): Int = 31 * changed.hashCode() + key.contentHashCode()

    override fun toString(): String = "SafetyGate(changed=$changed)"

    companion object {
        val CLEAR = SafetyGate(changed = false, key = null)
    }
}

/**
 * Reads the flag and the key on record in one store read ([MessagingRuntime.pendingKeyChange]), so the key is the one
 * the gate was raised for — never the 5200-iteration safety number.
 */
private suspend fun safetyGate(
    runtime: MessagingRuntime,
    peerAci: String,
): SafetyGate = runtime.pendingKeyChange(peerAci)?.let { SafetyGate(changed = true, key = it.key) } ?: SafetyGate.CLEAR

@Composable
private fun CloseRemovedConversation(id: String, exists: Boolean, onBack: () -> Unit) {
    var observed by remember(id) { mutableStateOf(false) }
    LaunchedEffect(exists) {
        if (exists) {
            observed = true
        } else if (observed) {
            onBack()
        }
    }
}

private fun uiState(
    conversation: ConversationRow?,
    messages: List<MessageRow>,
    selfAci: String,
    peerTyping: Boolean,
    safetyNumberChanged: Boolean,
): ConversationUiState = ConversationUiState(
    title = conversation?.let(ChatListFormat::displayTitle).orEmpty(),
    selfAci = selfAci,
    // Derived by ConversationDao from the identities table (MSGR-2.6-ANDROID): false unless the user verified.
    verified = conversation?.verified == true,
    safetyNumberChanged = safetyNumberChanged,
    timerSeconds = conversation?.expireTimerSeconds ?: 0,
    messages = messages,
    peerTyping = peerTyping,
)

/** Request, blocked or neither (MSGR-5.6-ANDROID), from the conversation row and whether the user just reported. */
private fun requestState(
    conversation: ConversationRow?,
    reported: Boolean,
): RequestState = when {
    conversation == null -> RequestState.None
    conversation.blocked -> RequestState.Blocked(reported)
    conversation.request -> RequestState.Request
    else -> RequestState.None
}

/**
 * True while [lifecycle] is RESUMED; also tells Messaging which conversation is on screen, so a message arriving
 * then is read at once. Cleared when the screen pauses or leaves.
 */
@Composable
private fun rememberResumed(
    lifecycle: Lifecycle,
    conversationId: String,
    unlocked: Boolean,
): Boolean {
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    // MSGR-33.9-ANDROID: a chat locked on this phone is never the one on screen, so nothing arriving is read.
    val visibleAllowed by rememberUpdatedState(unlocked)
    DisposableEffect(lifecycle, conversationId) {
        val observer =
            LifecycleEventObserver { _, event ->
                resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                when (event) {
                    Lifecycle.Event.ON_RESUME ->
                        Messaging.setVisibleConversation(conversationId.takeIf { visibleAllowed })
                    Lifecycle.Event.ON_PAUSE -> Messaging.setVisibleConversation(null)
                    else -> Unit
                }
            }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (Messaging.visibleConversation.value == conversationId) Messaging.setVisibleConversation(null)
        }
    }
    // The lock can change while resumed (the setting flipped, a policy arrived): follow it.
    LaunchedEffect(resumed, unlocked, conversationId) {
        if (resumed) Messaging.setVisibleConversation(conversationId.takeIf { unlocked })
    }
    return resumed
}

/**
 * "<Name> is typing": the peer's entry in the ONE typing map the chat list also reads (MSGR-22.1-ANDROID), re-read
 * on every change and once more when its 15 s run out ([rememberTypingSnapshot]), so the row goes on time unpolled.
 */
@Composable
private fun rememberPeerTyping(
    runtime: MessagingRuntime?,
    peerAci: String?,
): Boolean {
    val snapshot = rememberTypingSnapshot(runtime)
    return peerAci != null && peerAci in snapshot[TypingScope.Direct(peerAci)].orEmpty()
}

/**
 * The conversation's [PreviewController] (MSGR-5.12-ANDROID), on this composition's scope — leaving the conversation
 * drops a generate's result and, through [PreviewController.release], an unsent preview's thumbnail — generating
 * through the runtime's [MessagingRuntime.previews] (IO, off the protocol lock). Before the runtime is up a generate
 * fails as Network and the draft still sends.
 */
@Composable
private fun rememberPreviewController(
    runtime: MessagingRuntime?,
    conversation: ConversationRow?,
    conversationId: String,
): PreviewController {
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(runtime)
    val controller =
        remember(conversationId) {
            PreviewController(
                scope = scope,
                generator = { url ->
                    current?.previews?.generate(url) ?: PreviewDraft.Failed(url, PreviewFailure.Network)
                },
                discard = { thumbnail -> current?.previews?.discard(thumbnail) },
            )
        }
    // Leaving the conversation (Back, navigation, another conversationId) drops an unsent preview's upload file
    // (MSGR-11.44-ANDROID); `current` still holds the last runtime here, and release() does not suspend.
    DisposableEffect(controller) { onDispose { controller.release() } }
    // Privacy's "Link previews" (msgr.db's link_previews), and 1:1 chats only: a group text carries no preview.
    val setting = remember(runtime) { runtime?.db?.privacy?.linkPreviews ?: flowOf(false) }
    val linkPreviewsOn by setting.collectAsState(initial = false)
    val allowed = linkPreviewsOn && conversation?.kind == ConversationKind.Direct
    LaunchedEffect(controller, allowed) { controller.setEnabled(allowed) }
    return controller
}

/** msgr.db's [MessageDao], opened off the main thread; null while it opens or when it cannot be opened (logged). */
@Composable
private fun rememberMessageDao(): MessageDao? {
    val context = LocalContext.current.applicationContext
    val dao by produceState<MessageDao?>(initialValue = null, context) { value = openMessageDao(context) }
    return dao
}

private suspend fun openMessageDao(context: Context): MessageDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).messages }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "conversation_db_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.conversation"

/** Messages per page of the conversation window: what one re-read after a write costs at most, per page loaded. */
internal const val MESSAGE_PAGE = 100
