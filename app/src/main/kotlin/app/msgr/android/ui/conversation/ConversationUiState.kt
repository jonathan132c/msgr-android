package app.msgr.android.ui.conversation

import androidx.compose.ui.graphics.ImageBitmap
import app.msgr.core.conversation.VoiceSpeed
import app.msgr.core.groups.MemberRowState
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
    /**
     * The peer's identity key changed after the user verified it, and the user has not accepted the new one
     * (MSGR-2.6-ANDROID): the composer gives way to the "Accept new safety number" gate.
     */
    val safetyNumberChanged: Boolean = false,
    /** Voice-note playback (MSGR-5.4-ANDROID): which note is loaded, whether it plays, and the speed. */
    val voice: VoicePlayback = VoicePlayback(),
    /** The view-once message whose full-screen viewer is open, or null. */
    val viewOnceOpen: String? = null,
    /** Decrypts stored photos for display; the route backs it with the encrypted attachment store. */
    val images: AttachmentImages = AttachmentImages.None,
    /** A group conversation's composer mode and "@" candidates (MSGR-6.2-ANDROID); null for a direct one. */
    val group: GroupConversation? = null,
) {
    /** A count only: the title and messages must not reach a log line by accident. */
    override fun toString(): String = "ConversationUiState(messages=${messages.size})"
}

/** The voice-note player as the screen shows it: the loaded message, whether it is playing, and the speed. */
data class VoicePlayback(
    val messageId: String? = null,
    val playing: Boolean = false,
    val speed: VoiceSpeed = VoiceSpeed.Normal,
)

/** Loads a stored photo for display, decrypted into memory only. */
fun interface AttachmentImages {
    /** Attachment [index] of [messageId] as a bitmap, or null when it is not stored or cannot be decoded. */
    suspend fun load(
        messageId: String,
        index: Int,
    ): ImageBitmap?

    /** No photos (tests, and before the runtime is up). */
    companion object {
        /** Loads nothing. */
        val None = AttachmentImages { _, _ -> null }
    }
}

/** A photo picked to send, waiting on its preview sheet for the "View once" choice (MSGR-5.4-ANDROID). */
data class PickedPhoto(
    val uri: android.net.Uri,
    val preview: ImageBitmap? = null,
    val viewOnce: Boolean = false,
) {
    override fun toString(): String = "PickedPhoto(viewOnce=$viewOnce)"
}

/**
 * What the composer holds: its text, the message being replied to, whether the attachment menu is open, the photo
 * waiting on its preview sheet, and whether the microphone is recording.
 */
data class ComposerState(
    val text: String = "",
    val replyTo: MessageRow? = null,
    val attachMenuOpen: Boolean = false,
    val picked: PickedPhoto? = null,
    val recording: Boolean = false,
    /** The ACIs picked in the "@" picker for this draft (MSGR-6.2-ANDROID), in pick order. */
    val mentions: List<String> = emptyList(),
) {
    override fun toString(): String = "ComposerState(replying=${replyTo != null}, recording=$recording)"
}

/** The screen's events; the route turns them into Messaging calls and navigation. */
// detekt TooManyFunctions: one event per control on the Conversation artboard; splitting the interface would split the
// one object the route implements and the screen tests fake.
@Suppress("TooManyFunctions")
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

    // MSGR-5.4-ANDROID. Defaulted, so a screen test implements only the events it drives.

    /** "Add attachment": open (or close) the menu of Photos & videos / File. */
    fun onAddAttachment() = Unit

    /** The menu's "Photos & videos": open the system photo picker. */
    fun onPickMedia() = Unit

    /** The menu's "File": open the system document picker. */
    fun onPickFile() = Unit

    /** The preview sheet's "View once" toggle. */
    fun onToggleViewOnce(viewOnce: Boolean) = Unit

    /** The preview sheet's "Send". */
    fun onSendPicked() = Unit

    /** The preview sheet's "Cancel". */
    fun onCancelPicked() = Unit

    /** "Record voice message" pressed: start recording (asking for the microphone the first time). */
    fun onVoiceStart() = Unit

    /** The press was released: stop and send the recording. */
    fun onVoiceRelease() = Unit

    /** The press was cancelled (dragged off, interrupted): discard the recording. */
    fun onVoiceCancel() = Unit

    /** A voice note's play/pause. */
    fun onTogglePlay(message: MessageRow) = Unit

    /** A voice note's speed label: 1x → 1.5x → 2x → 1x. */
    fun onCycleSpeed() = Unit

    /** A received, downloaded view-once photo was tapped: open the full-screen viewer. */
    fun onOpenViewOnce(message: MessageRow) = Unit

    /** The viewer was closed (Back or X): the photo is deleted and the row reads "Photo viewed". */
    fun onCloseViewOnce() = Unit

    /**
     * The oldest loaded message scrolled into view: load an older page if there is one (MSGR-11.18-ANDROID — the
     * screen holds a bounded window of the history, not all of it). A no-op by default.
     */
    fun onReachedOldest() = Unit

    /** The header's name was tapped: open the "Verify safety number" screen (MSGR-2.6-ANDROID). A no-op by default. */
    fun onOpenSafetyNumber() = Unit

    /** The header's timer subtitle was tapped: open the Timer screen (MSGR-5.2-ANDROID). A no-op by default. */
    fun onOpenTimer() = Unit

    /** "Accept new safety number" on the gate: trust the peer's new key so sending works again. A no-op by default. */
    fun onAcceptSafetyNumber() = Unit

    /** A group's header was tapped: open Group info (MSGR-6.2-ANDROID). A no-op by default. */
    fun onOpenGroupInfo() = Unit

    /** A member was picked in the "@" picker: complete the mention (MSGR-6.2-ANDROID). A no-op by default. */
    fun onMention(member: MemberRowState) = Unit
}
