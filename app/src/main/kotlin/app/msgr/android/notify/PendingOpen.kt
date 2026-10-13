package app.msgr.android.notify

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The conversation a tapped notification asked to open (MSGR-3.7-ANDROID): MainActivity records it, the chat shell
 * navigates there once it is on screen (after any app-lock unlock) and [consume]s it. Conversation ids are random
 * UUIDs, so an id another app might put in the launch intent opens nothing.
 */
object PendingOpen {
    private val pending = MutableStateFlow<String?>(null)

    /** The conversation to open, or null. */
    val conversationId: StateFlow<String?> = pending.asStateFlow()

    /** Asks the shell to open [conversationId]. */
    fun open(conversationId: String) {
        pending.value = conversationId
    }

    /** The shell opened [conversationId]; a newer request is kept. */
    fun consume(conversationId: String) {
        pending.compareAndSet(conversationId, null)
    }
}
