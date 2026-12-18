package app.msgr.android.ui.conversation

import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.core.conversation.VoiceSpeed
import app.msgr.core.groups.MemberRowState
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.PinnedBannerModel
import app.msgr.core.messaging.StoredReaction
import app.msgr.core.previews.PreviewDraft

/**
 * The pinned banner: "Pinned: [text]" and "[position] of [count]" (MSGR-5.6-ANDROID: from :core's PinnedBannerModel).
 * Tapping it shows the next pin and scrolls to [messageId].
 */
data class PinnedBanner(
    val text: String,
    val position: Int,
    val count: Int,
    val messageId: String? = null,
) {
    override fun toString(): String = "PinnedBanner($position of $count)"

    /** Building one from :core's model. */
    companion object {
        /** The banner [model] describes. */
        fun of(model: PinnedBannerModel): PinnedBanner {
            val current = model.current
            return PinnedBanner(current.text, model.position, model.count, current.messageId)
        }
    }
}

/**
 * The long-press menu of [message] (MSGR-5.6-ANDROID): the six quick reactions and the full picker ([pickerOpen]),
 * Reply, Edit when [canEdit] (this account's own text inside 24 h), Pin or Unpin by [pinned], and Copy.
 */
data class MessageMenuState(
    val message: MessageRow,
    val canEdit: Boolean,
    val pinned: Boolean,
    val pickerOpen: Boolean = false,
    /** This account's current reaction on [message], or null; picking it again removes it. */
    val ownReaction: String? = null,
)

/**
 * A message request or a block (MSGR-5.6-ANDROID). [Request]: the messages sit above Accept / Block / Report and
 * there is no composer. [Blocked]: neither — just the line saying so ("Reported on this device and blocked" when
 * [Blocked.reported]).
 */
sealed interface RequestState {
    /** An ordinary conversation: the composer. */
    data object None : RequestState

    /** A message request not yet accepted. */
    data object Request : RequestState

    /** The peer is blocked; [reported] when the user reported them from this screen. */
    data class Blocked(
        val reported: Boolean = false,
    ) : RequestState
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
    /**
     * A full window may hide older rows (MSGR-34.1-ANDROID), so the oldest loaded row is not known to be the
     * conversation's first and gets no first-message label; false (the default) = [messages] is the whole history.
     */
    val olderMessagesMayExist: Boolean = false,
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
    /** The normal photo open in the zoomable image viewer and what it shows, or null (MSGR-5.8-ANDROID). */
    val imageOpen: ImageOpen? = null,
    /** Decrypts stored photos for display; the route backs it with the encrypted attachment store. */
    val images: AttachmentImages = AttachmentImages.None,
    /** Decrypts and decodes stored GIFs for animated playback (MSGR-5.14-ANDROID); the route backs it like [images]. */
    val gifs: AttachmentGifs = AttachmentGifs.None,
    val videos: EncryptedAttachmentStore? = null,
    /** A group conversation's composer mode and "@" candidates (MSGR-6.2-ANDROID); null for a direct one. */
    val group: GroupConversation? = null,
    /** Whether this is a message request or a blocked chat, which replace the composer (MSGR-5.6-ANDROID). */
    val requestState: RequestState = RequestState.None,
    /** Every reaction on the shown messages, by message id (MSGR-5.6-ANDROID). */
    val reactions: Map<String, List<StoredReaction>> = emptyMap(),
    /** The open long-press menu, or null. */
    val menu: MessageMenuState? = null,
    /** Bumped with the message to scroll to each time the pinned banner is tapped; null before the first tap. */
    val scrollTo: Pair<String, Int>? = null,
    /** A one-line notice under the list ("Couldn't reach the server…"); null when there is none. */
    val notice: String? = null,
    /**
     * The header's "Voice call" / "Video call" start a call (MSGR-8.2-ANDROID): only in an accepted, unblocked 1:1 chat
     * whose safety number is not waiting to be accepted.
     */
    val callsEnabled: Boolean = true,
    /**
     * The peer's decoded profile picture for the header tile (MSGR-2.14-ANDROID), or null — no key shared, no picture,
     * or an unreadable file — when the tile shows the initials of [title].
     */
    val peerAvatar: ImageBitmap? = null,
    /**
     * MSGR-33.6-ANDROID: the peer's primary device allows screenshots, so the header tile carries the warning dot. The
     * route derives it through :core's ScreenshotWarning, so it is false for a group and for Note to Self.
     */
    val peerScreenshotsAllowed: Boolean = false,
    /**
     * This conversation's chat background, decoded (MSGR-29.1-ANDROID), drawn behind the message list; null for the
     * default background.
     */
    val chatBackground: ImageBitmap? = null,
    /**
     * The wall clock a story reply's quote is judged against at render time (MSGR-23.5-ANDROID): "Story no longer
     * available" once the quoted story's expiry passed. Injected so a test pins it.
     */
    val clock: () -> Long = System::currentTimeMillis,
    /**
     * Set while this phone allows screenshots in a chat that requires them blocked (MSGR-33.9-ANDROID): the screen then
     * draws the header and the lock card and NOTHING else — no list, notice, banner, composer or viewer.
     */
    val screenshotLock: ScreenshotLock? = null,
    /** Any of the peer's devices reports being locked out of this chat: a banner above the composer, which stays. */
    val peerLocked: Boolean = false,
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

/**
 * Loads a stored GIF for animated playback (MSGR-5.14-ANDROID), decrypted and decoded in memory only — never cached
 * beyond its bubble and never written out as plaintext.
 */
fun interface AttachmentGifs {
    /** Attachment [index] of [messageId], decoded ([GifLoad.Playing]) or not ([GifLoad.Fallback]: shown as a file). */
    suspend fun load(
        messageId: String,
        index: Int,
    ): GifLoad<Drawable>

    /** No GIFs (tests, and before the runtime is up): every GIF shows the generic file presentation. */
    companion object {
        /** Decodes nothing. */
        val None = AttachmentGifs { _, _ -> GifLoad.Fallback }
    }
}

/**
 * What the image viewer shows for the open photo (MSGR-5.8-ANDROID): [Loading] while it downloads or decodes,
 * [DownloadFailed] when no copy could be fetched (the viewer offers "Try again"), [Unavailable] when the stored copy
 * cannot be decrypted or is no image (nothing to retry), or the photo itself ([Ready]).
 */
sealed interface ImageLoad {
    /** Downloading, or decrypting and decoding on IO. */
    data object Loading : ImageLoad

    /** The download failed or the stored copy is missing; a retry downloads it again. */
    data object DownloadFailed : ImageLoad

    /** The stored copy cannot be decrypted or decoded. */
    data object Unavailable : ImageLoad

    /** The decoded photo, in memory only. */
    class Ready(
        val bitmap: ImageBitmap,
    ) : ImageLoad
}

/** The photo open in the image viewer — attachment [index] of [messageId] — and what the viewer shows for it. */
data class ImageOpen(
    val messageId: String,
    val index: Int,
    val load: ImageLoad = ImageLoad.Loading,
)

/** A photo picked to send, waiting on its preview sheet for the "View once" choice (MSGR-5.4-ANDROID). */
data class PickedPhoto(
    val uri: android.net.Uri,
    val preview: ImageBitmap? = null,
    val viewOnce: Boolean = false,
    val preparing: Boolean = false,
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
    /** This account's own message being edited (MSGR-5.6-ANDROID): Send saves the field as its new text. */
    val editing: MessageRow? = null,
    /**
     * The draft's link preview (MSGR-5.12-ANDROID): what the chip above the composer offers or shows. Owned by the
     * route's PreviewController; Send is never blocked by it.
     */
    val linkPreview: PreviewDraft = PreviewDraft.NoUrl,
    val sendingPhoto: PickedPhoto? = null,
    val showsSendingPhoto: Boolean = false,
) {
    override fun toString(): String {
        val editingNow = editing != null
        return "ComposerState(replying=${replyTo != null}, editing=$editingNow, recording=$recording)"
    }
}

/** The screen's events; the route turns them into Messaging calls and navigation. */
// detekt TooManyFunctions: one event per control on the Conversation artboard; splitting the interface would split the
// one object the route implements and the screen tests fake.
@Suppress("TooManyFunctions")
interface ConversationActions {
    /** "Back to chats". */
    fun onBack()

    /** "Voice call" or, with [video], "Video call" (MSGR-8.2-ANDROID). */
    fun onStartCall(video: Boolean) = Unit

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

    /** The composer's "Camera" (MSGR-31.21-ANDROID): the shared camera, whose review sends to this conversation. */
    fun onOpenCamera() = Unit

    /** The menu's "Photos & videos": open the system photo picker. */
    fun onPickMedia() = Unit

    fun onPickVideo() = Unit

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
     * A normal photo's thumbnail — or its loading, failed or unavailable note — was tapped: open attachment [index] of
     * [message] in the zoomable image viewer (MSGR-5.8-ANDROID). Never a view-once photo.
     */
    fun onOpenImage(
        message: MessageRow,
        index: Int,
    ) = Unit

    /** The image viewer was closed (Back or X); the photo stays as it was. */
    fun onCloseImage() = Unit

    /** The image viewer's "Try again" after a failed download. */
    fun onRetryImage() = Unit

    /**
     * The oldest loaded message scrolled into view: load an older page if there is one (MSGR-11.18-ANDROID — the
     * screen holds a bounded window of the history, not all of it). A no-op by default.
     */
    fun onReachedOldest() = Unit

    /**
     * The changed-identity banner's link: open the "Verify safety number" screen (MSGR-2.6-ANDROID). Since
     * MSGR-18.1-ANDROID the header no longer calls it ([onOpenContactProfile]). A no-op by default.
     */
    fun onOpenSafetyNumber() = Unit

    /**
     * A direct conversation's header avatar and name were tapped: open the peer's contact profile (MSGR-18.1-ANDROID),
     * where Verify safety number now lives. A no-op by default.
     */
    fun onOpenContactProfile() = Unit

    /** The header's timer subtitle was tapped: open the Timer screen (MSGR-5.2-ANDROID). A no-op by default. */
    fun onOpenTimer() = Unit

    /** "Accept new safety number" on the gate: trust the peer's new key so sending works again. A no-op by default. */
    fun onAcceptSafetyNumber() = Unit

    /** A group's header was tapped: open Group info (MSGR-6.2-ANDROID). A no-op by default. */
    fun onOpenGroupInfo() = Unit

    /** A member was picked in the "@" picker: complete the mention (MSGR-6.2-ANDROID). A no-op by default. */
    fun onMention(member: MemberRowState) = Unit

    // MSGR-5.6-ANDROID: reactions, edits, pins, message requests. Defaulted like the attachment events.

    /** A bubble was long-pressed (or its "Message options" accessibility action used): open its menu. */
    fun onMessageMenu(message: MessageRow) = Unit

    /** The menu was dismissed (scrim tap, Back, or "Close menu"). */
    fun onDismissMenu() = Unit

    /** A reaction was picked for [message]; null removes this account's reaction. */
    fun onReact(
        message: MessageRow,
        emoji: String?,
    ) = Unit

    /** "More reactions": open the full emoji picker in the menu. */
    fun onOpenEmojiPicker() = Unit

    /** "Edit" on this account's own message: the composer takes its text. */
    fun onEdit(message: MessageRow) = Unit

    /** The editing chip's cancel. */
    fun onCancelEdit() = Unit

    /** "Pin" or "Unpin" ([unpin]) on [message]. */
    fun onPin(
        message: MessageRow,
        unpin: Boolean,
    ) = Unit

    /** "Copy": the message text onto the clipboard, marked sensitive. */
    fun onCopy(message: MessageRow) = Unit

    /** The pinned banner was tapped: show the next pin and scroll to it. */
    fun onPinnedBannerTap() = Unit

    /** The request bar's "Accept". */
    fun onAcceptRequest() = Unit

    /** The request bar's "Block". */
    fun onBlockRequest() = Unit

    /** The request bar's "Report": block plus a local report. */
    fun onReportRequest() = Unit

    // MSGR-5.12-ANDROID: link previews. Defaulted like the attachment events.

    /**
     * The preview chip's "Try again" after a failure: the only manual fetch of the linked site. An offered preview is
     * generated by the route's PreviewController by itself (MSGR-5.19-ANDROID).
     */
    fun onGeneratePreview() = Unit

    /** The preview chip's "Remove preview": the draft sends text only and nothing more is fetched for this link. */
    fun onRemovePreview() = Unit

    // MSGR-29.1-ANDROID: the chat background, from the overflow menu or the background long-press sheet. Defaulted.

    /** "Change chat background": open the system photo picker; the chosen photo becomes this chat's background. */
    fun onChangeChatBackground() = Unit

    /** "Remove chat background": restore this chat's default background. */
    fun onRemoveChatBackground() = Unit

    /** The lock card's "Turn on Block screenshots" (MSGR-33.9-ANDROID): switch the setting on and unlock the chat. */
    fun onTurnOnBlockScreenshots() = Unit
}
