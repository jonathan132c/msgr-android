package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.TypingAction
import java.util.concurrent.ConcurrentHashMap

/** How long a typing "started" counts: the sender repeats it at most this often, the receiver forgets it after it. */
const val TYPING_WINDOW_MS = 10_000L

/**
 * The composer's side of typing indicators (MSGR-3.6-ANDROID): `started` on the first keystroke and then at most
 * once per [TYPING_WINDOW_MS] while the text keeps changing; `stopped` on send or when the field empties — and only
 * after a `started` went out. Nothing at all is sent when typing_indicators is off, or for a muted, blocked or
 * request conversation. Runs on the injected [clock]; nothing here sleeps. [send] delivers one typing content to a
 * peer (in :app, through MessageSender off the main thread).
 *
 * A blocked conversation is [ConversationRow.blocked] (MSGR-5.6-ANDROID); the [blocked] parameters add a caller's own
 * knowledge of a block on top of it.
 */
class TypingSender(
    private val prefs: MessagingPrefs,
    private val clock: () -> Long,
    private val send: (peerAci: String, content: Content.Typing) -> Unit,
) {
    /** When the last `started` went out, per conversation id. */
    private val startedAt = HashMap<String, Long>()

    /** The composer text of [conversation] is now [text]. */
    @Synchronized
    fun onTextChanged(
        conversation: ConversationRow,
        text: String,
        blocked: Boolean = false,
    ) {
        val peer = peerOf(conversation, blocked)
        if (peer == null) {
            startedAt.remove(conversation.id)
            return
        }
        val now = clock()
        if (text.isEmpty()) {
            if (startedAt.remove(conversation.id) != null) send(peer, Content.Typing(TypingAction.Stopped, now))
            return
        }
        val last = startedAt[conversation.id]
        if (last == null || now - last >= TYPING_WINDOW_MS) {
            startedAt[conversation.id] = now
            send(peer, Content.Typing(TypingAction.Started, now))
        }
    }

    /** The composer of [conversation] just sent its text. */
    @Synchronized
    fun onSent(
        conversation: ConversationRow,
        blocked: Boolean = false,
    ) {
        val wasTyping = startedAt.remove(conversation.id) != null
        val peer = peerOf(conversation, blocked)
        if (wasTyping && peer != null) send(peer, Content.Typing(TypingAction.Stopped, clock()))
    }

    /** The peer to tell, or null when typing must not be sent for [conversation] at all. */
    private fun peerOf(
        conversation: ConversationRow,
        blocked: Boolean,
    ): String? {
        val allowed =
            prefs.typingIndicators() &&
                conversation.kind == ConversationKind.Direct &&
                !conversation.muted &&
                !conversation.request &&
                !conversation.blocked &&
                !blocked
        return conversation.peerAci?.takeIf { allowed }
    }
}

/**
 * Who is typing, per peer ACI (MSGR-3.6-ANDROID): a received `started` holds for [TYPING_WINDOW_MS] on the injected
 * [clock] unless a `stopped` (or a message from that peer) clears it first. [onChange] runs after every change so
 * :app can re-render; [typingSince] lets it schedule the auto-clear without sleeping here.
 */
class TypingState(
    private val clock: () -> Long,
) {
    private val startedAt = ConcurrentHashMap<String, Long>()

    /** Called after every change, on the thread that made it. */
    @Volatile
    var onChange: () -> Unit = {}

    /** A typing content from [peerAci] arrived; `started` counts from [at] (receipt time). */
    fun onReceived(
        peerAci: String,
        action: TypingAction,
        at: Long = clock(),
    ) {
        when (action) {
            TypingAction.Started -> startedAt[peerAci] = at
            TypingAction.Stopped -> startedAt.remove(peerAci)
        }
        onChange()
    }

    /** [peerAci] sent a message, which ends its typing. */
    fun clear(peerAci: String) {
        if (startedAt.remove(peerAci) != null) onChange()
    }

    /** True while [peerAci]'s last `started` is younger than [TYPING_WINDOW_MS]. */
    fun isTyping(peerAci: String): Boolean {
        val since = startedAt[peerAci] ?: return false
        return clock() - since < TYPING_WINDOW_MS
    }

    /** When [peerAci]'s current `started` arrived, or null; it stops counting at that + [TYPING_WINDOW_MS]. */
    fun typingSince(peerAci: String): Long? = startedAt[peerAci]
}
