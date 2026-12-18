package app.msgr.android.ui.contact

import androidx.compose.ui.graphics.ImageBitmap
import app.msgr.core.profile.ContactTitle

/**
 * Everything [ContactProfileScreen] renders (MSGR-18.1-ANDROID), as plain values so a test can seed it directly.
 * [profileName] and [username] are null when unknown, which hides their rows.
 */
data class ContactProfileUiState(
    val title: String,
    val profileName: String? = null,
    val username: String? = null,
    val avatar: ImageBitmap? = null,
    /** MSGR-33.6-ANDROID: the contact's primary device allows screenshots, so the avatar carries the warning dot. */
    val screenshotsAllowed: Boolean = false,
    val verified: Boolean = false,
    val timerSeconds: Int = 0,
    val muted: Boolean = false,
    val blocked: Boolean = false,
    /** Voice / Video follow the conversation header's call buttons: the one CallPolicy rule. */
    val callsEnabled: Boolean = true,
    /** A one-line notice under the Block button ("Could not reach the server…"), or null. */
    val notice: String? = null,
    /**
     * The private nickname (MSGR-18.4-ANDROID), null when none is set: the Nickname row reads "Nickname: <it>" (else
     * "Add nickname") and, while set and the identity is known, the subtitle names [nicknamedName].
     */
    val nickname: String? = null,
    /** Known profile name, else username, for identity copy; null omits the subtitle and makes sheet copy generic. */
    val nicknamedName: String? = null,
    /** The empty-field sheet preview's display title, including address-book and Unknown fallbacks. */
    val nicknamePreviewTitle: String = ContactTitle.UNKNOWN,
    /** MSGR-33.9-ANDROID: this account's stored requirement that the peer block screenshots (the "Require" switch). */
    val screenshotsRequired: Boolean = false,
) {
    /** Flags only: a name, username or nickname never reaches a log line. */
    override fun toString(): String {
        val flags = "verified=$verified, muted=$muted, blocked=$blocked, nickname=${nickname != null}"
        return "ContactProfileUiState($flags)"
    }
}

/** The screen's events; the route turns them into the flows that already exist. All no-ops by default. */
@Suppress("TooManyFunctions")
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

    /** "Require screenshot blocking" was switched to [required] (MSGR-33.9-ANDROID): one policy to the peer. */
    fun onToggleScreenshots(required: Boolean) = Unit

    /** "Block <first name>", once the confirmation dialog was confirmed. */
    fun onBlock() = Unit

    /** "Unblock <first name>". */
    fun onUnblock() = Unit

    /** MSGR-18.4-ANDROID: the sheet's "Save nickname" with the field's text (trimmed by the save rule). */
    fun onSaveNickname(text: String) = Unit

    /** MSGR-18.4-ANDROID: the sheet's "Remove nickname". */
    fun onRemoveNickname() = Unit
}
