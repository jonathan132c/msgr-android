package app.msgr.android.ui.conversation

import app.msgr.core.messaging.MessageRow

/** The pinned banner: "Pinned: [text]" and "[position] of [count]". Rendering only until MSGR-5.6-ANDROID. */
data class PinnedBanner(
    val text: String,
    val position: Int,
    val count: Int,
) {
    override fun toString(): String = "PinnedBanner($position of $count)"
}

/**
 * Everything [ConversationScreen] renders, as plain values so the screen is stateless and a test can seed it
 * directly. [messages] are oldest first; a row is outgoing when its sender is [selfAci].
 */
data class ConversationUiState(
    val title: String,
    val selfAci: String,
    val verified: Boolean = false,
    val timerSeconds: Int = 0,
    val pinned: PinnedBanner? = null,
    val messages: List<MessageRow> = emptyList(),
    val peerTyping: Boolean = false,
) {
    /** A count only: the title and messages must not reach a log line by accident. */
    override fun toString(): String = "ConversationUiState(messages=${messages.size})"
}

/** What the composer holds: its text and the message being replied to, if any. */
data class ComposerState(
    val text: String = "",
    val replyTo: MessageRow? = null,
) {
    override fun toString(): String = "ComposerState(replying=${replyTo != null})"
}

/** The screen's events; the route turns them into Messaging calls and navigation. */
interface ConversationActions {
    /** "Back to chats". */
    fun onBack()

    /** The composer's text changed. */
    fun onComposerChange(text: String)

    /** "Send" was tapped with non-blank text. */
    fun onSend()

    /** A bubble was swiped right (or the Reply action used): quote it. */
    fun onReply(message: MessageRow)

    /** The reply chip's cancel. */
    fun onCancelReply()

    /** A failed message was tapped: retry it. */
    fun onRetry(message: MessageRow)

    /**
     * The oldest loaded message scrolled into view: load an older page if there is one (MSGR-11.18-ANDROID — the
     * screen holds a bounded window of the history, not all of it). A no-op by default.
     */
    fun onReachedOldest() = Unit
}
