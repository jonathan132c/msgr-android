package app.msgr.core.profile

import app.msgr.core.chatlist.ConversationKind

/**
 * Where the screenshot warning dot may show (MSGR-33.6-ANDROID): on a PERSON's avatar whose stored flag is true, never
 * on a group's avatar and never on Note to Self. One rule, so every surface that draws a conversation avatar agrees.
 */
object ScreenshotWarning {
    /** True for a direct conversation whose peer is in [allowed], the set of accounts whose flag opened to true. */
    fun shows(
        kind: ConversationKind,
        peerAci: String?,
        allowed: Set<String>,
    ): Boolean = kind == ConversationKind.Direct && peerAci != null && peerAci in allowed
}
