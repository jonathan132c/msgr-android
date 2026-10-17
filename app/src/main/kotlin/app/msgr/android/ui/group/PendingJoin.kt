package app.msgr.android.ui.group

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The group invite a link asked to join (MSGR-6.2-ANDROID): MainActivity records the link id parsed by :core's
 * GroupLinks from an App Link or msgr://g/ intent, and the chat shell asks "Join this group?" once it is on screen
 * (after any app-lock unlock), joining only on the user's Join, and [consume]s it either way. Only a safe path
 * segment ever gets here, so a crafted intent can name nothing but a link.
 */
object PendingJoin {
    private val pending = MutableStateFlow<String?>(null)

    /** The invite link id to join, or null. */
    val linkId: StateFlow<String?> = pending.asStateFlow()

    /** Asks the shell to join invite [linkId]. */
    fun join(linkId: String) {
        pending.value = linkId
    }

    /** The shell handled [linkId]; a newer request is kept. */
    fun consume(linkId: String) {
        pending.compareAndSet(linkId, null)
    }
}
