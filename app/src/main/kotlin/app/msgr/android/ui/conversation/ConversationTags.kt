package app.msgr.android.ui.conversation

import app.msgr.android.ui.chatlist.ChatListTags

/** Test tags for conversation-screen nodes that have no unique visible text to match on (MSGR-3.6-ANDROID). */
// detekt TooManyFunctions: one per-message tag builder per tagged part of a row; splitting the object would scatter
// the screen's tags across files.
@Suppress("TooManyFunctions")
object ConversationTags {
    /** The screen root: still the chat list's conversation tag, so opening a conversation from the list is proven. */
    const val ROOT = ChatListTags.CONVERSATION

    /** The message list. */
    const val LIST = "conversation.list"

    /** The composer's text field. */
    const val COMPOSER_FIELD = "conversation.composer"

    /** The composer's Camera button (MSGR-31.21-ANDROID). */
    const val CAMERA = "conversation.camera"

    /**
     * The header's avatar and name block: a direct conversation's opens the contact profile (MSGR-18.1-ANDROID; it
     * opened Verify safety number before), a group's opens Group info (MSGR-6.2-ANDROID).
     */
    const val OPEN_PROFILE = "conversation.openProfile"

    /** The header's avatar wrapper (MSGR-33.6-ANDROID), the box the screenshot warning dot is anchored to. */
    const val HEADER_AVATAR = "conversation.headerAvatar"

    /** The header tile's profile picture (MSGR-2.14-ANDROID), present only while the peer's avatar is shown. */
    const val HEADER_AVATAR_PHOTO = "conversation.headerAvatarPhoto"

    /** The header tile's initials placeholder, shown when there is no picture to show (MSGR-2.14-ANDROID). */
    const val HEADER_AVATAR_INITIALS = "conversation.headerAvatarInitials"

    /** The verified badge after a verified contact's name in the header (MSGR-30.2-ANDROID). */
    const val VERIFIED_BADGE = "conversation.verifiedBadge"

    /** The header's timer subtitle, which opens the Timer screen (MSGR-5.2-ANDROID). */
    const val OPEN_TIMER = "conversation.openTimer"

    /** The accept gate that replaces the composer while a verified contact's key changed (MSGR-2.6-ANDROID). */
    const val SAFETY_NUMBER_GATE = "conversation.safetyNumberGate"

    /** The gate's "Accept new safety number" button. */
    const val ACCEPT_SAFETY_NUMBER = "conversation.acceptSafetyNumber"

    /** A safety-number change notice row's tag (the row also carries [message] for its id). */
    fun safetyNumberNotice(id: String): String = "conversation.safetyNumberNotice.$id"

    /** A story reply's quote block in message [id]'s bubble (MSGR-23.5-ANDROID). */
    fun storyQuote(id: String): String = "conversation.storyQuote.$id"

    /** The full-screen view-once viewer (MSGR-5.4-ANDROID). */
    const val VIEW_ONCE_VIEWER = "conversation.viewOnceViewer"

    /** The zoomable image viewer of a normal photo (MSGR-5.8-ANDROID), its photo, Close, and its states. */
    const val IMAGE_VIEWER = "conversation.imageViewer"
    const val IMAGE_VIEWER_IMAGE = "conversation.imageViewer.image"
    const val IMAGE_VIEWER_CLOSE = "conversation.imageViewer.close"
    const val IMAGE_VIEWER_LOADING = "conversation.imageViewer.loading"
    const val IMAGE_VIEWER_FAILED = "conversation.imageViewer.failed"
    const val IMAGE_VIEWER_RETRY = "conversation.imageViewer.retry"
    const val IMAGE_VIEWER_UNAVAILABLE = "conversation.imageViewer.unavailable"

    /** The attachment menu above the composer. */
    const val ATTACH_MENU = "conversation.attachMenu"

    /** The picked photo's preview sheet. */
    const val PICKED_SHEET = "conversation.pickedSheet"

    /** A group's composer replacement: "Only admins can send messages" / "Waiting for an admin to approve". */
    const val GROUP_NOTICE = "conversation.groupNotice"

    /** The "@" member picker above a group's composer (MSGR-6.2-ANDROID). */
    const val MENTION_PICKER = "conversation.mentionPicker"

    /** The bar that replaces the composer in a message request (MSGR-5.6-ANDROID), and its three buttons. */
    const val REQUEST_BAR = "conversation.requestBar"
    const val REQUEST_ACCEPT = "conversation.requestAccept"
    const val REQUEST_BLOCK = "conversation.requestBlock"
    const val REQUEST_REPORT = "conversation.requestReport"

    /** The line that replaces the composer once the peer is blocked. */
    const val BLOCKED_BAR = "conversation.blockedBar"

    /** The long-press message menu and its full emoji picker. */
    const val MESSAGE_MENU = "conversation.messageMenu"
    const val EMOJI_PICKER = "conversation.emojiPicker"

    /** The pinned banner. */
    const val PINNED_BANNER = "conversation.pinnedBanner"

    /**
     * The "N new messages" pill centred above the composer while messages arrive with the list scrolled away from the
     * bottom (MSGR-21.4-ANDROID); a tap scrolls to the newest row.
     */
    const val NEW_MESSAGES = "conversation.newMessages"

    /** The "Editing message" chip above the composer. */
    const val EDITING_CHIP = "conversation.editingChip"

    /**
     * The composer's link-preview chip (MSGR-5.12-ANDROID), its "Try again" (only after a failure since
     * MSGR-5.19-ANDROID: an offered preview generates by itself) and its "Remove preview".
     */
    const val PREVIEW_CHIP = "conversation.previewChip"
    const val PREVIEW_GENERATE = "conversation.previewGenerate"
    const val PREVIEW_REMOVE = "conversation.previewRemove"

    /** Message [id]'s link-preview card and its parts (MSGR-5.12-ANDROID). */
    fun previewCard(id: String): String = "conversation.previewCard.$id"

    fun previewHost(id: String): String = "conversation.previewHost.$id"

    fun previewTitle(id: String): String = "conversation.previewTitle.$id"

    fun previewDescription(id: String): String = "conversation.previewDescription.$id"

    fun previewImage(id: String): String = "conversation.previewImage.$id"

    /** The reaction chips under message [id]. */
    fun reactions(id: String): String = "conversation.reactions.$id"

    /** The "<Name> is typing" row (MSGR-3.16-ANDROID): one polite live-region description for the whole row. */
    const val TYPING_ROW = "conversation.typingRow"

    /** Typing dot [index] (0, 1, 2 from the start); each is hidden from accessibility, so only tests find it. */
    fun typingDot(index: Int): String = "conversation.typingDot.$index"

    /** A message row's tag: its id, so a test can find the row it seeded. */
    fun message(id: String): String = "conversation.message.$id"

    /** The day-and-time label above message [id] after a long pause (MSGR-34.1-ANDROID); absent when it has none. */
    fun timeLabel(id: String): String = "conversation.timeLabel.$id"

    /**
     * Message [id]'s bubble with its reaction chips, inside the full-width [message] row: the area its long-press menu
     * covers (MSGR-29.1-ANDROID); the row's space beside it belongs to the chat background.
     */
    fun bubble(id: String): String = "conversation.bubble.$id"

    /** The large body of message [id] when it is one or two emoji, drawn without a bubble (MSGR-5.21-ANDROID). */
    fun emojiBody(id: String): String = "conversation.emojiBody.$id"

    /** The chat background photo behind the message list (MSGR-29.1-ANDROID), present only while one is set. */
    const val CHAT_BACKGROUND = "conversation.chatBackground"

    /** The message list's container, whose uncovered background takes the background long-press. */
    const val BACKGROUND_AREA = "conversation.backgroundArea"

    /** The header's three-dot overflow button and its menu (MSGR-29.1-ANDROID). */
    const val OVERFLOW_BUTTON = "conversation.overflowButton"

    const val OVERFLOW_MENU = "conversation.overflowMenu"

    /** The change-chat-background sheet a background long-press opens (MSGR-29.1-ANDROID). */
    const val BACKGROUND_OPTIONS = "conversation.backgroundOptions"

    /** The lock card shown instead of messages and composer while the chat is locked on this phone (MSGR-33.9). */
    const val SCREENSHOT_LOCK_CARD = "conversation.screenshotLockCard"

    /** The lock card's "Turn on Block screenshots" button. */
    const val SCREENSHOT_LOCK_BUTTON = "conversation.screenshotLockButton"

    /** The banner directly above the composer while the peer reports locked (MSGR-33.9). */
    const val SCREENSHOT_BANNER = "conversation.screenshotBanner"
}
