package app.msgr.core.messaging

import app.msgr.core.blocks.BlocksClient
import app.msgr.core.blocks.BlocksFailure
import app.msgr.core.blocks.BlocksResult
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.ReceiptType
import app.msgr.core.log.Logger
import java.util.Locale

/** What Accept, Block, Unblock or Report did (MSGR-5.6-ANDROID); a value carrying no aci. */
sealed interface RequestActionResult {
    /** Done. For Accept, [receiptSent] says whether the one delivery receipt naming the held messages went out. */
    data class Done(
        val receiptSent: Boolean = false,
    ) : RequestActionResult

    /** No such conversation, or it has no peer. */
    data object NoConversation : RequestActionResult

    /** The block-list call failed with [failure]; nothing changed on this device. */
    data class Failed(
        val failure: BlocksFailure,
    ) : RequestActionResult
}

/**
 * Message requests and blocking (MSGR-5.6-ANDROID):
 *
 * - A first incoming message from an aci with no conversation opens one with request = 1 ([MessageReceiver]); while
 *   it is a request no delivery receipt, read receipt or typing indicator goes to the sender.
 * - [accept] clears request and sends the receipts held meanwhile as ONE delivery receipt naming every held message
 *   ([heldReceipts] — the request's incoming messages, already stored, so nothing extra survives a restart).
 * - [block] is PUT /accounts/blocks/{aci} and then conversations.blocked = 1: the row leaves the chat list,
 *   [MessageSender] refuses to send to the aci, and [MessageReceiver] acknowledges and drops its envelopes BEFORE
 *   decrypting them.
 * - [report] is [block] plus a local reports row; there is no server report route.
 * - [unblock] is DELETE then blocked = 0; [reconcile] makes the local flags match GET /accounts/blocks, both ways.
 *
 * A failed block-list call changes nothing locally, so the device never claims a block the relay does not enforce.
 * Blocking; :app runs the store parts on msgr.db's writer and the receipt send under the protocol lock.
 */
class MessageRequests(
    private val messages: MessageStore,
    private val sender: ContentSender,
    private val blocks: BlocksClient,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** Accept: [conversationId] stops being a request and the held delivery receipts go out as one. */
    // detekt ReturnCount: no conversation, no peer and nothing held each end early with their own result.
    @Suppress("ReturnCount")
    fun accept(conversationId: String): RequestActionResult {
        val conversation = messages.conversation(conversationId) ?: return RequestActionResult.NoConversation
        val peer = conversation.peerAci ?: return RequestActionResult.NoConversation
        val held = if (conversation.request) heldReceipts(messages.messages(conversationId), peer) else emptyList()
        messages.setRequest(conversationId, false)
        if (held.isEmpty()) return RequestActionResult.Done()
        val result = sender.send(peer, Content.Receipt(ReceiptType.Delivery, held), clock())
        if (result != SendResult.Sent) logger?.warn(TAG, "held_receipt_send_failed")
        return RequestActionResult.Done(receiptSent = result == SendResult.Sent)
    }

    /** Block [peerAci]: the relay first, then this device. */
    fun block(peerAci: String): RequestActionResult = when (val result = blocks.block(peerAci)) {
        is BlocksResult.Success -> {
            messages.setBlocked(peerAci, blocked = true, now = clock())
            logger?.info(TAG, "blocked")
            RequestActionResult.Done()
        }
        is BlocksFailure -> failed(result)
    }

    /** Report [peerAci]: [block], then a local reports row ("Reported on this device and blocked"). */
    fun report(peerAci: String): RequestActionResult = block(peerAci).also {
        if (it is RequestActionResult.Done) messages.insertReport(peerAci, clock())
    }

    /** Unblock [peerAci]: DELETE on the relay, then blocked = 0 here. */
    fun unblock(peerAci: String): RequestActionResult = when (val result = blocks.unblock(peerAci)) {
        is BlocksResult.Success -> {
            messages.setBlocked(peerAci, blocked = false, now = clock())
            RequestActionResult.Done()
        }
        is BlocksFailure -> failed(result)
    }

    /**
     * GET /accounts/blocks and make conversations.blocked match it both ways — an aci blocked on another device is
     * blocked here, and one unblocked there is unblocked here. Run on every foreground; a failed GET changes nothing.
     */
    fun reconcile(): RequestActionResult = when (val result = blocks.list()) {
        is BlocksResult.Success -> {
            val server = result.value.toSet()
            val now = clock()
            val local = messages.blockedConversations().mapNotNull { it.peerAci }
            local.filter { it.lowercase(Locale.ROOT) !in server }.forEach { messages.setBlocked(it, false, now) }
            val localLower = local.map { it.lowercase(Locale.ROOT) }.toSet()
            server.filter { it !in localLower }.forEach { messages.setBlocked(it, true, now) }
            RequestActionResult.Done()
        }
        is BlocksFailure -> failed(result)
    }

    private fun failed(failure: BlocksFailure): RequestActionResult = RequestActionResult.Failed(failure).also {
        logger?.warn(TAG, "blocks_call_failed")
    }

    /** Which messages a request holds receipts for. */
    companion object {
        private const val TAG = "msgr.requests"

        /** The kinds that get a delivery receipt on arrival — and so are held while a conversation is a request. */
        val RECEIPTED_KINDS: Set<MessageKind> =
            setOf(MessageKind.Text, MessageKind.Voice, MessageKind.ViewOnce, MessageKind.Attachment)

        /** The sent_at of each message [peerAci] sent among [rows] that a delivery receipt would name, oldest first. */
        fun heldReceipts(
            rows: List<MessageRow>,
            peerAci: String,
        ): List<Long> = rows
            .filter { it.senderAci == peerAci && it.kind in RECEIPTED_KINDS }
            .map { it.sentAt }
            .distinct()
            .sorted()

        /** True when nothing may be sent to [conversation]'s peer automatically: receipts, typing, read state. */
        fun isSilenced(conversation: ConversationRow?): Boolean = conversation != null &&
            (conversation.request || conversation.blocked)
    }
}
