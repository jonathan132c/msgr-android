package app.msgr.core.screenshots

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.SendResult

/**
 * Lock feedback (MSGR-33.9-ANDROID, part 6 (c)): tells a direct chat's peer whether THIS device is locked out of it.
 * [evaluate] computes [ScreenshotPrivacy.locked] for the chat; when the result differs from the last state this device
 * SENT for it — no state sent yet counts as different, which covers the first evaluation after an install — it sends
 * one screenshotLock 1:1 to the peer's devices through [sender] and records the state ONLY after [SendResult.Sent], so
 * a failed send is re-sent by the next evaluation. A screenshotLock is never synced to this account's own devices
 * ([app.msgr.core.messaging.MessageSender] syncs no lock) and never sent for a group.
 *
 * Nothing is sent for Note to Self, a message request or a blocked chat (a stranger must not learn this phone's
 * state), nor while the Block screenshots setting is unread ([blockScreenshots] null): that state is not known yet.
 * Blocking, like [app.msgr.core.messaging.MessageReceiver]: call it under the protocol lock. Logs event names only.
 */
// detekt ReturnCount: [evaluate] is three guard clauses (not eligible, unchanged, a failed send) and the sent result.
@Suppress("ReturnCount")
class ScreenshotLockFeedback(
    private val messages: MessageStore,
    private val store: ScreenshotPolicyStore,
    private val sender: ContentSender,
    private val clock: () -> Long,
    /** This device's Block screenshots setting; null while it has not been read. */
    private val blockScreenshots: () -> Boolean?,
    private val logger: Logger? = null,
) {
    /** Re-evaluates [peerAci]'s direct chat and sends the lock state when it changed. True when a document was sent. */
    fun evaluate(peerAci: String): Boolean {
        val setting = blockScreenshots()
        if (!worthTellingPeer(setting, messages.findDirectConversation(peerAci))) return false
        val locked = ScreenshotPrivacy.locked(setting, store.theirs(peerAci))
        if (store.lastSentLock(peerAci) == locked) return false
        val now = clock()
        val result = sender.send(peerAci, Content.ScreenshotLock(now, locked), now)
        if (result != SendResult.Sent) {
            logger?.warn(TAG, "screenshot_lock_send_failed")
            return false
        }
        store.recordSentLock(peerAci, locked)
        logger?.info(TAG, "screenshot_lock_sent")
        return true
    }

    /**
     * A lock state is told only for an accepted, unblocked direct chat (not Note to Self, a request or a blocked chat)
     * and only once the Block screenshots setting has been read.
     */
    private fun worthTellingPeer(
        setting: Boolean?,
        conversation: ConversationRow?,
    ): Boolean {
        if (setting == null || conversation == null) return false
        return conversation.kind == ConversationKind.Direct && !conversation.request && !conversation.blocked
    }

    private companion object {
        const val TAG = "msgr.screenshots"
    }
}
