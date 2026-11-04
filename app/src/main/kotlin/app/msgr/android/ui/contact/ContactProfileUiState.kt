package app.msgr.android.ui.contact

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Everything [ContactProfileScreen] renders (MSGR-18.1-ANDROID), as plain values so a test can seed it directly.
 * [profileName] and [username] are null when unknown, which hides their rows.
 */
data class ContactProfileUiState(
    val title: String,
    val profileName: String? = null,
    val username: String? = null,
    val avatar: ImageBitmap? = null,
    val verified: Boolean = false,
    val timerSeconds: Int = 0,
    val muted: Boolean = false,
    val blocked: Boolean = false,
    /** Voice / Video follow the conversation header's call buttons: the one CallPolicy rule. */
    val callsEnabled: Boolean = true,
    /** A one-line notice under the Block button ("Could not reach the server…"), or null. */
    val notice: String? = null,
) {
    /** Flags only: a name or username never reaches a log line. */
    override fun toString(): String = "ContactProfileUiState(verified=$verified, muted=$muted, blocked=$blocked)"
}

/** The screen's events; the route turns them into the flows that already exist. All no-ops by default. */
interface ContactProfileActions {
    /** The back control (and the system Back): to the conversation. */
    fun onBack() = Unit

    /** "Message": back to the conversation. */
    fun onMessage() = Unit

    /** "Voice" or, with [video], "Video": a call, exactly as the conversation header starts one. */
    fun onStartCall(video: Boolean) = Unit

    /** "Disappearing messages": the existing Timer screen. */
    fun onOpenTimer() = Unit

    /** "Verify safety number": the existing Verify safety number screen. */
    fun onOpenVerify() = Unit

    /** "Mute notifications": flip the conversation's stored muted flag. */
    fun onToggleMute() = Unit

    /** "Block <first name>", once the confirmation dialog was confirmed. */
    fun onBlock() = Unit

    /** "Unblock <first name>". */
    fun onUnblock() = Unit
}
