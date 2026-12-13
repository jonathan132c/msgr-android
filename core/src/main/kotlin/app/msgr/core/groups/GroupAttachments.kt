package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.StoredAttachment

/**
 * MSGR-6.14-ANDROID: an already-uploaded attachment message to a group (MSGR-6.12-IOS's contract) — the row first,
 * then the document, with its `groupId`, through [GroupSender.send]: encrypted ONCE into ONE PUT /groups/{id}/messages
 * that addresses every member device and this account's own other devices (MSGR-6.17-ANDROID). [GroupManager.send]'s
 * row-then-send template, for attachments. Blocking and NOT thread-safe: :app runs it under the protocol lock.
 */
class GroupAttachments(
    private val store: GroupStore,
    private val messages: MessageStore,
    private val sender: GroupSender,
    private val selfAci: String,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /**
     * Stores [attachments] (already uploaded, with their local copies under [id]) as an outgoing [kind] row named [id]
     * in group [groupId] and sends it: Sent when the relay took the batch, Failed otherwise. Refused with
     * [GroupFailure.NotFound] / [GroupFailure.NotAllowed] — nothing stored, no request — for a group not held, while
     * this device is pending approval or has left, or when sendMessages is admins and this account is a member.
     */
    // detekt ReturnCount: a group not held and a refused sender each end early, before anything is stored.
    @Suppress("ReturnCount")
    fun send(
        groupId: String,
        kind: MessageKind,
        attachments: List<StoredAttachment>,
        body: String?,
        id: String,
    ): GroupOutcome {
        require(kind in Outbox.ATTACHMENT_KINDS) { "not an attachment kind: $kind" }
        require(attachments.isNotEmpty()) { "an attachment message needs an attachment" }
        val record = store.group(groupId) ?: return GroupFailure.NotFound
        if (!sender.canSend(record)) return GroupFailure.NotAllowed
        val now = clock()
        val timer = record.state?.timerSeconds?.takeIf { it > 0 }
        val row =
            MessageRow(
                id = id,
                conversationId = groupId,
                senderAci = selfAci,
                sentAt = now,
                receivedAt = now,
                body = body,
                status = MessageStatus.Sending,
                kind = kind,
                attachments = attachments,
            ).let { ExpiryRules.outgoing(it, timer) }
        messages.insertMessage(row, incoming = false)
        val pointers = attachments.sortedBy { it.index }.map { it.pointer }
        val wireTimer = row.expireTimerSeconds.takeIf { it > 0 }
        // MSGR-31.19-ANDROID: the caption of an ordinary attachment rides in the document; a voice duration never does.
        val content =
            Content.Attachment(
                now,
                pointers,
                wireTimer,
                body = Outbox.attachmentCaption(kind, body),
                groupId = groupId,
            )
        val outcome = sender.send(groupId, content, now)
        val sent = outcome == GroupOutcome.Done
        messages.advanceStatus(id, if (sent) MessageStatus.Sent else MessageStatus.Failed)
        if (!sent) logger?.warn(TAG, "group_attachment_send_failed")
        return outcome
    }

    private companion object {
        const val TAG = "msgr.groups"
    }
}

/** What [AttachmentDelivery.deliver] came to. */
enum class AttachmentDelivered {
    /** A 1:1 (or Note to Self) message, queued in the Outbox: its attempts follow. */
    Queued,

    /** A group message the relay took: the row is Sent. */
    Sent,

    /** A group message stored and sent, but the relay did not take it: the row is Failed. */
    Failed,

    /** A group message refused before anything was stored or sent; its uploads and local copies are discarded. */
    Refused,
}

/**
 * MSGR-6.14-ANDROID: where an uploaded attachment message goes. A group conversation has no peer, so the Outbox (which
 * sends 1:1 to the conversation's peerAci) would fail it every time; it goes through [groups] instead, once, and its
 * encrypted outbox files ([deleteOutboxFile]) are deleted once that send is over, as the Outbox does (MSGR-11.22). A
 * refused group send also drops the local copies kept under the message id ([discardLocal]). Everything else goes to
 * [outbox] unchanged. Blocking: :app calls it under the protocol lock.
 */
class AttachmentDelivery(
    private val outbox: Outbox,
    private val groups: GroupAttachments,
    private val deleteOutboxFile: (String) -> Unit,
    private val discardLocal: (messageId: String) -> Unit,
) {
    /** Sends uploaded [attachments] (a [kind] message named [id], [body] a voice note's duration) to [conversation]. */
    fun deliver(
        conversation: ConversationRow,
        kind: MessageKind,
        attachments: List<StoredAttachment>,
        body: String?,
        id: String,
    ): AttachmentDelivered {
        if (conversation.kind != ConversationKind.Group) {
            outbox.enqueueAttachment(conversation.id, kind, attachments, body, id)
            return AttachmentDelivered.Queued
        }
        val outcome = groups.send(conversation.id, kind, attachments, body, id)
        attachments.mapNotNull { it.outboxFile }.forEach(deleteOutboxFile)
        return when (outcome) {
            GroupOutcome.Done -> AttachmentDelivered.Sent
            GroupFailure.NotFound, GroupFailure.NotAllowed -> AttachmentDelivered.Refused.also { discardLocal(id) }
            else -> AttachmentDelivered.Failed
        }
    }
}
