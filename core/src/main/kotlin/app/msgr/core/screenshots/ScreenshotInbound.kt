package app.msgr.core.screenshots

import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.ReceiveResult
import java.util.UUID

/**
 * The receive half of screenshot privacy (MSGR-33.9-ANDROID), split out of MessageReceiver the way StoryReactionInbound
 * is. The rules, from docs/content-schema.md "Screenshot privacy":
 *
 * - a screenshotPolicy from X changes only [RequirementDirection.Theirs] of X's chat — never this account's own
 *   requirement — and only strictly newest wins. A change inserts ONE incoming system row; a stale or unchanged one
 *   inserts none and is [ReceiveResult.Ignored];
 * - a screenshotPolicy synced from this account's own other device changes [RequirementDirection.Mine] of the
 *   destination's chat and inserts the outgoing "You …" row only when it changed;
 * - a text's `blockScreenshotters: true` only RELEARNS a requirement (never a row), and a text without it never clears
 *   one;
 * - a screenshotLock updates that one device's report and inserts nothing.
 *
 * None of them creates a conversation (a document for a chat this device does not hold is [ReceiveResult.Ignored]; a
 * text relearns the requirement itself), and none is a notification candidate: only `Stored` is. Logs event names only.
 */
// detekt ReturnCount: each handler is a run of guard clauses (no chat, stale, unchanged), each a typed result.
@Suppress("ReturnCount")
class ScreenshotInbound(
    private val messages: MessageStore,
    private val store: ScreenshotPolicyStore,
    private val selfAci: String,
    /** The peer's requirement of this device changed (policy or relearned text): the lock state may need re-sending. */
    private val onTheirsChanged: (peerAci: String) -> Unit,
    private val logger: Logger? = null,
) {
    /** [source]'s screenshotPolicy [policy], decrypted at [now] from envelope [guid]. */
    fun onPolicy(
        source: String,
        policy: Content.ScreenshotPolicy,
        now: Long,
        guid: String,
    ): ReceiveResult {
        val conversation = messages.findDirectConversation(source)
        if (source == selfAci || conversation == null) {
            logger?.info(TAG, "screenshot_policy_no_chat_ignored")
            return ReceiveResult.Ignored
        }
        val flag = policy.blockScreenshotters
        val applied = store.applyRequirement(source, RequirementDirection.Theirs, flag, policy.timestamp)
        if (applied != RequirementApplied.Changed) {
            logger?.info(TAG, "screenshot_policy_${applied.name.lowercase()}_ignored")
            return ReceiveResult.Ignored
        }
        messages.insertMessage(
            row(conversation.id, source, policy, now, outgoing = false),
            incoming = true,
            envelopeGuid = guid,
        )
        onTheirsChanged(source)
        return ReceiveResult.ScreenshotPolicyUpdated
    }

    /** This account's own other device sent [policy] to [destinationAci]: the destination's chat holds its own. */
    fun onSyncedPolicy(
        destinationAci: String,
        policy: Content.ScreenshotPolicy,
        now: Long,
        guid: String,
    ): ReceiveResult {
        if (destinationAci == selfAci) return ReceiveResult.Ignored
        val conversation = messages.findDirectConversation(destinationAci)
        val flag = policy.blockScreenshotters
        val applied = store.applyRequirement(destinationAci, RequirementDirection.Mine, flag, policy.timestamp)
        if (applied != RequirementApplied.Changed) {
            logger?.info(TAG, "screenshot_policy_synced_${applied.name.lowercase()}_ignored")
            return ReceiveResult.Ignored
        }
        if (conversation != null) {
            messages.insertMessage(
                row(conversation.id, selfAci, policy, now, outgoing = true),
                incoming = false,
                envelopeGuid = guid,
            )
        }
        return ReceiveResult.ScreenshotPolicyUpdated
    }

    /** [source]'s screenshotLock [lock] from its device [deviceId]: that device's report, no row, no notification. */
    fun onLock(
        source: String,
        deviceId: Int,
        lock: Content.ScreenshotLock,
    ): ReceiveResult {
        if (source == selfAci || messages.findDirectConversation(source) == null) {
            logger?.info(TAG, "screenshot_lock_no_chat_ignored")
            return ReceiveResult.Ignored
        }
        val stored = store.applyLockReport(source, deviceId, lock.locked, lock.timestamp)
        if (!stored) logger?.info(TAG, "screenshot_lock_stale_ignored")
        return if (stored) ReceiveResult.ScreenshotLockUpdated else ReceiveResult.Ignored
    }

    /**
     * A text from [source] carrying `blockScreenshotters: true` (relearn the peer's requirement) — or, for a text this
     * account's own other device sent to [source], this account's. Only true relearns, only strictly newest wins, and
     * it never writes a row; a text without the field never reaches here.
     */
    fun onTextField(
        direction: RequirementDirection,
        peerAci: String,
        text: Content.Text,
    ) {
        if (!text.blockScreenshotters || peerAci == selfAci) return
        // Already true: nothing to relearn, and the stored timestamp must not move past a policy still in flight.
        if (store.requirement(peerAci, direction)?.required == true) return
        val applied = store.applyRequirement(peerAci, direction, required = true, timestamp = text.timestamp)
        if (applied == RequirementApplied.Changed && direction == RequirementDirection.Theirs) onTheirsChanged(peerAci)
    }

    private fun row(
        conversationId: String,
        senderAci: String,
        policy: Content.ScreenshotPolicy,
        now: Long,
        outgoing: Boolean,
    ) = MessageRow(
        id = UUID.randomUUID().toString(),
        conversationId = conversationId,
        senderAci = senderAci,
        sentAt = policy.timestamp,
        receivedAt = now,
        body = ScreenshotPrivacy.body(policy.blockScreenshotters),
        status = if (outgoing) MessageStatus.Sent else null,
        kind = MessageKind.ScreenshotPolicy,
    )

    private companion object {
        const val TAG = "msgr.screenshots"
    }
}
