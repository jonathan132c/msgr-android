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

    /** A message row's tag: its id, so a test can find the row it seeded. */
    fun message(id: String): String = "conversation.message.$id"
}
