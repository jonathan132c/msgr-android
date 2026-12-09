package app.msgr.core.profile

import app.msgr.core.chatlist.ConversationKind

/**
 * The warning dot's pure rules (MSGR-33.6-ANDROID): which avatars can carry it, and what stored flag shows it. The dot
 * itself is :app's ScreenshotWarningDot; keeping the rules here lets them test on the JVM.
 */
object ScreenshotWarning {
    /**
     * The account whose flag a conversation row's avatar shows: [peerAci] for a direct chat, and null for a group or
     * Note to Self — a group avatar is not a person's, and Note to Self's peer is this account's OWN aci, which must
     * never read as "a person who allows screenshots".
     */
    fun personAci(
        kind: ConversationKind,
        peerAci: String?,
    ): String? = if (kind == ConversationKind.Direct) peerAci else null

    /** The dot shows only for a stored flag of true: false, absent and unreadable (both null) show none. */
    fun shows(stored: Boolean?): Boolean = stored == true
}
