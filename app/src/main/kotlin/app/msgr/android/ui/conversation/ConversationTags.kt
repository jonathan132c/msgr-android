package app.msgr.android.ui.conversation

import app.msgr.android.ui.chatlist.ChatListTags

/** Test tags for conversation-screen nodes that have no unique visible text to match on (MSGR-3.6-ANDROID). */
object ConversationTags {
    /** The screen root: still the chat list's conversation tag, so opening a conversation from the list is proven. */
    const val ROOT = ChatListTags.CONVERSATION

    /** The message list. */
    const val LIST = "conversation.list"

    /** The composer's text field. */
    const val COMPOSER_FIELD = "conversation.composer"

    /** The header's name, which opens the safety-number screen (MSGR-2.6-ANDROID). */
    const val OPEN_SAFETY_NUMBER = "conversation.openSafetyNumber"

    /** The header's timer subtitle, which opens the Timer screen (MSGR-5.2-ANDROID). */
    const val OPEN_TIMER = "conversation.openTimer"

    /** The accept gate that replaces the composer while a verified contact's key changed (MSGR-2.6-ANDROID). */
    const val SAFETY_NUMBER_GATE = "conversation.safetyNumberGate"

    /** The gate's "Accept new safety number" button. */
    const val ACCEPT_SAFETY_NUMBER = "conversation.acceptSafetyNumber"

    /** A safety-number change notice row's tag (the row also carries [message] for its id). */
    fun safetyNumberNotice(id: String): String = "conversation.safetyNumberNotice.$id"

    /** The full-screen view-once viewer (MSGR-5.4-ANDROID). */
    const val VIEW_ONCE_VIEWER = "conversation.viewOnceViewer"

    /** The attachment menu above the composer. */
    const val ATTACH_MENU = "conversation.attachMenu"

    /** The picked photo's preview sheet. */
    const val PICKED_SHEET = "conversation.pickedSheet"

    /** A group's composer replacement: "Only admins can send messages" / "Waiting for an admin to approve". */
    const val GROUP_NOTICE = "conversation.groupNotice"

    /** The "@" member picker above a group's composer (MSGR-6.2-ANDROID). */
    const val MENTION_PICKER = "conversation.mentionPicker"

    /** A message row's tag: its id, so a test can find the row it seeded. */
    fun message(id: String): String = "conversation.message.$id"
}
