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

    /** The verified check after a row's name (MSGR-2.6-ANDROID), present only for a verified peer. */
    fun verifiedBadge(id: String): String = "chatlist.verified.$id"

    /** A row's profile picture (MSGR-2.14-ANDROID), present only while the peer's decoded avatar is shown. */
    fun avatarPhoto(id: String): String = "chatlist.avatarPhoto.$id"

    /** A row's initials placeholder, shown when there is no picture to show (MSGR-2.14-ANDROID). */
    fun avatarInitials(id: String): String = "chatlist.avatarInitials.$id"

    /** A conversation row's tag: its id, so a test can find the row it seeded. */
    fun row(id: String): String = "chatlist.row.$id"
}
