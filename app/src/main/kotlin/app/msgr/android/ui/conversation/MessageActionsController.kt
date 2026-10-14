package app.msgr.android.ui.conversation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.R
import app.msgr.android.db.ConversationExtras
import app.msgr.android.messaging.ConversationActionsRuntime
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageActionResult
import app.msgr.core.messaging.MessageMutations
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.PinnedBannerModel
import app.msgr.core.messaging.RequestActionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The conversation's reactions, edits, pins and message-request state (MSGR-5.6-ANDROID), kept out of
 * ConversationRoute like the AttachmentController: the open long-press menu, the pinned banner's current pin and
 * scroll request, whether the user just reported the peer, and a one-line failure notice. Every protocol or network
 * call goes through [ConversationActionsRuntime]; nothing here logs content. Main thread only.
 */
// detekt TooManyFunctions: it implements the MSGR-5.6 half of ConversationActions, one function per control.
@Suppress("TooManyFunctions")
internal class MessageActionsController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val runtime: () -> MessagingRuntime?,
    private val conversation: () -> ConversationRow?,
    private val clock: () -> Long,
) {
    var menu by mutableStateOf<MessageMenuState?>(null)
        private set
    var reported by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var scrollTo by mutableStateOf<Pair<String, Int>?>(null)
        private set

    /** The pinned message the banner shows, so it stays put across re-reads until the next tap. */
    var bannerMessageId by mutableStateOf<String?>(null)
        private set

    /** Opens [message]'s menu over [extras] (its pins and this account's reaction). */
    fun open(
        message: MessageRow,
        extras: ConversationExtras,
    ) {
        val self = runtime()?.selfAci ?: return
        menu =
            MessageMenuState(
                message = message,
                canEdit = MessageMutations.checkEdit(message, self, clock()) == null,
                pinned = extras.pins.any { it.messageId == message.id },
                ownReaction = extras.reactions[message.id]?.firstOrNull { it.authorAci == self }?.emoji,
            )
    }

    fun dismiss() {
        menu = null
    }

    fun openPicker() {
        menu = menu?.copy(pickerOpen = true)
    }

    fun react(
        message: MessageRow,
        emoji: String?,
    ) {
        menu = null
        launchAction("react_failed") { it.react(message, emoji) }
    }

    fun pin(
        message: MessageRow,
        unpin: Boolean,
    ) {
        menu = null
        launchAction("pin_failed") { it.pin(message, unpin) }
    }

    /** Saves [target]'s new [body]; a refusal (the 24 h window closed meanwhile) shows a notice. */
    fun saveEdit(
        target: MessageRow,
        body: String,
    ) {
        launchAction("edit_failed") { actions ->
            actions.edit(target, body).also {
                if (it is MessageActionResult.Refused) notice = context.getString(R.string.conversation_edit_refused)
            }
        }
    }

    /** Puts [message]'s text on the clipboard, marked sensitive. */
    fun copy(message: MessageRow) {
        menu = null
        val clip = ClipData.newPlainText(context.getString(R.string.conversation_copy_label), message.body.orEmpty())
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    }

    /** The banner was tapped while it showed [banner]: show the next pin and scroll to it. */
    fun bannerTap(banner: PinnedBannerModel?) {
        val next = banner?.next() ?: return
        bannerMessageId = next.current.messageId
        scrollTo = next.current.messageId to (scrollTo?.second ?: 0) + 1
    }

    fun accept() {
        val id = conversation()?.id ?: return
        launchRequest("accept_failed") { it.accept(id) }
    }

    fun block() {
        val peer = conversation()?.peerAci ?: return
        launchRequest("block_failed") { it.block(peer) }
    }

    fun report() {
        val peer = conversation()?.peerAci ?: return
        launchRequest("report_failed") { actions ->
            actions.report(peer).also { if (it is RequestActionResult.Done) reported = true }
        }
    }

    private fun launchAction(
        event: String,
        block: suspend (ConversationActionsRuntime) -> MessageActionResult,
    ) {
        val actions = runtime()?.actions ?: return
        scope.launch { Messaging.guarded(event) { block(actions) } }
    }

    private fun launchRequest(
        event: String,
        block: suspend (ConversationActionsRuntime) -> RequestActionResult,
    ) {
        val actions = runtime()?.actions ?: return
        notice = null
        scope.launch {
            val result = Messaging.guarded(event) { block(actions) }
            if (result == null || result is RequestActionResult.Failed) {
                notice = context.getString(R.string.request_action_failed)
            }
        }
    }

    private companion object {
        /** ClipDescription.EXTRA_IS_SENSITIVE's value (API 33; minSdk 26 reads the literal, as UsernameRoute does). */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}

/** The [MessageActionsController] of one conversation screen. */
@Composable
internal fun rememberMessageActionsController(
    runtime: () -> MessagingRuntime?,
    conversation: () -> ConversationRow?,
    clock: () -> Long,
): MessageActionsController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context) { MessageActionsController(context, scope, runtime, conversation, clock) }
}
