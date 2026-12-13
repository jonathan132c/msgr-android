package app.msgr.android.ui.chatlist

/** Test tags for chat-list nodes that have no unique visible text to match on (MSGR-3.5-ANDROID). */
object ChatListTags {
    const val SEARCH_FIELD = "chatlist.search"
    const val LIST = "chatlist.list"
    const val NEW_MESSAGE_FIELD = "chatlist.newMessage.field"

    /** The New-message sheet's "Find contacts" row (MSGR-2.8-ANDROID). */
    const val FIND_CONTACTS = "chatlist.newMessage.findContacts"

    /** The New-message sheet's "New group" row (MSGR-6.2-ANDROID). */
    const val NEW_GROUP = "chatlist.newGroup"

    /** The New-message sheet's inline problem line (not found, lookup failed, not available yet). */
    const val NEW_MESSAGE_PROBLEM = "chatlist.newMessage.problem"

    /** The message-request banner card, so a test can measure it against its own text. */
    const val REQUEST_BANNER = "chatlist.requestBanner"

    /** The message-request list the banner opens (MSGR-5.6-ANDROID), and one request in it by conversation id. */
    const val REQUESTS = "chatlist.requests"

    fun request(id: String): String = "chatlist.request.$id"

    /** The conversation destination (a stub until the conversation screen lands): proof a navigation settled. */
    const val CONVERSATION = "chatlist.conversation"

    /**
     * The verified badge on a row's avatar (MSGR-30.2-ANDROID; MSGR-2.6-ANDROID's check after the name before it),
     * present only for a verified one-to-one peer.
     */
    fun verifiedBadge(id: String): String = "chatlist.verified.$id"

    /** A row's avatar with its badge overlay (MSGR-30.2-ANDROID): described "Verified" only when verified. */
    fun avatar(id: String): String = "chatlist.avatar.$id"

    /**
     * A row's screenshot warning dot (MSGR-33.6-ANDROID), present only on a one-to-one peer's avatar whose stored flag
     * is true; never on a group or Note to Self.
     */
    fun screenshotDot(id: String): String = "chatlist.screenshotDot.$id"

    /** A row's unread-count badge, filled with the accent fade (MSGR-27.11-ANDROID). */
    fun unreadBadge(id: String): String = "chatlist.unread.$id"

    /** A row's profile picture (MSGR-2.14-ANDROID), present only while the peer's decoded avatar is shown. */
    fun avatarPhoto(id: String): String = "chatlist.avatarPhoto.$id"

    /** A row's initials placeholder, shown when there is no picture to show (MSGR-2.14-ANDROID). */
    fun avatarInitials(id: String): String = "chatlist.avatarInitials.$id"

    /** A conversation row's tag: its id, so a test can find the row it seeded. */
    fun row(id: String): String = "chatlist.row.$id"

    /** A row's trailing time-column text (MSGR-34.5-ANDROID), present when the row shows a time or Pinned. */
    fun time(id: String): String = "chatlist.time.$id"

    // Folder options menu (MSGR-3.15-ANDROID). "Delete folder" is both the menu's item and the confirm sheet's button,
    // so the menu's nodes carry tags of their own.

    /** The menu card, the full-screen scrim behind it, and its three items. */
    const val FOLDER_MENU = "chatlist.folderMenu"
    const val FOLDER_MENU_SCRIM = "chatlist.folderMenu.scrim"
    const val FOLDER_MENU_EDIT = "chatlist.folderMenu.edit"
    const val FOLDER_MENU_REORDER = "chatlist.folderMenu.reorder"
    const val FOLDER_MENU_DELETE = "chatlist.folderMenu.delete"

    /** The chat list's own undo bar after a delete from the menu. */
    const val FOLDER_UNDO_BAR = "chatlist.folderUndoBar"

    /**
     * The shell's dim over the tab bar while a folder menu is open (MSGR-11.53-ANDROID): the screen's scrim stops at
     * the chat list's edge, so the shell carries the modality on past it.
     */
    const val SHELL_MENU_SCRIM = "chatlist.folderMenu.shellScrim"

    /** A chip in the chip row, by its filter's key (a folder may be named "All"). */
    fun chip(key: String): String = "chatlist.chip.$key"

    // Typing in the chat list (MSGR-22.1-ANDROID).

    /** A row's typing preview (text + dots), present only while it shows typing; and its text. */
    const val TYPING = "chatlist.typing"
    const val TYPING_TEXT = "chatlist.typing.text"

    /** One of the typing preview's three dots, 0 first; hidden from accessibility, so tagged for measuring. */
    fun typingDot(index: Int): String = "chatlist.typingDot.$index"

    /** A row's normal preview text (or its "Draft: …"), present while it is not showing typing. */
    const val PREVIEW_TEXT = "chatlist.preview.text"
}
