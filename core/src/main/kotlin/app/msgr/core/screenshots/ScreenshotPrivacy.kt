package app.msgr.core.screenshots

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageKind

/**
 * The screenshot-privacy rules every surface shares (MSGR-33.9-ANDROID; docs/content-schema.md "Screenshot privacy"),
 * pure so the bubble, the chat-list preview, the notification and the lock card cannot drift apart.
 */
object ScreenshotPrivacy {
    /**
     * Part 5: a chat is LOCKED on this device when the chat requires blocking ([required]: the peer's requirement for
     * a direct chat, the group's flag for a group) and the device allows screenshots. [blockScreenshots] is the
     * device's Block screenshots setting, or null while it is not read yet — which counts as allowing, so a chat shows
     * no content before the setting is known (fail closed).
     */
    fun locked(
        blockScreenshots: Boolean?,
        required: Boolean,
    ): Boolean = required && blockScreenshots != true

    /**
     * The ids of the [rows] that are LOCKED on this phone (the chat list's "Locked: screenshots allowed" rows): a
     * direct chat whose peer is in [requiredPeers], or a group in [blockingGroups], while [blockScreenshots] is not
     * true (null, unread, counts as allowing). A row of any other kind (Note to Self) is never locked. A requirement
     * set that has not been read yet (null) counts as requiring every chat of its kind — fail closed, like the
     * setting — so no preview shows before it is known.
     */
    fun lockedChats(
        rows: List<ConversationRow>,
        requiredPeers: Set<String>?,
        blockingGroups: Set<String>?,
        blockScreenshots: Boolean?,
    ): Set<String> = rows
        .filter { row ->
            val required =
                when (row.kind) {
                    ConversationKind.Direct -> requiredPeers == null || row.peerAci in requiredPeers
                    ConversationKind.Group -> blockingGroups == null || row.id in blockingGroups
                    ConversationKind.Self -> false
                }
            locked(blockScreenshots, required)
        }.map { it.id }
        .toSet()

    /** The system row's sentence for [kind] with body [required], part 6 (a) and (b); [name] null = this account's. */
    fun sentence(
        kind: MessageKind,
        required: Boolean,
        name: String?,
    ): String = when {
        name == null && required -> YOU_REQUIRED
        name == null -> YOU_STOPPED
        kind == MessageKind.GroupScreenshotPolicy && required -> GROUP_REQUIRED
        kind == MessageKind.GroupScreenshotPolicy -> GROUP_STOPPED
        required -> "$name requires screenshot blocking"
        else -> "$name stopped requiring screenshot blocking"
    }

    /** "true" / "false": the body a policy row stores, and the only two values [requiredOf] reads. */
    fun body(required: Boolean): String = required.toString()

    /** The requirement a policy row's [body] records; an unreadable body reads as "stopped requiring". */
    fun requiredOf(body: String?): Boolean = body == "true"

    /** What the chat list shows instead of a locked chat's preview (part 5). */
    const val LOCKED_PREVIEW = "Locked: screenshots allowed"

    const val YOU_REQUIRED = "You required screenshot blocking"
    const val YOU_STOPPED = "You stopped requiring screenshot blocking"
    const val GROUP_REQUIRED = "Screenshot blocking is now required in this group"
    const val GROUP_STOPPED = "Screenshot blocking is no longer required in this group"
}
