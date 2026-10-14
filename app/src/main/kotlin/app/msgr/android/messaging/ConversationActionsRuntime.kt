package app.msgr.android.messaging

import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.core.blocks.DefaultBlocksClient
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.MessageActionResult
import app.msgr.core.messaging.MessageActions
import app.msgr.core.messaging.MessageRequests
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.RequestActionResult

/**
 * The conversation screen's door to reactions, edits, pins, message requests and blocking (MSGR-5.6-ANDROID): :core's
 * [MessageActions] and [MessageRequests] wired to msgr.db and MsgrHttp, under the same threading rule as
 * [MessagingRuntime] — anything that encrypts or sends runs under the protocol lock ([Messaging.protocolWork]); the
 * block-list calls, which touch only HTTP and the message store, run off it ([Messaging.storeWork]). Every function is
 * main-safe.
 */
class ConversationActionsRuntime internal constructor(
    private val actions: MessageActions,
    private val requests: MessageRequests,
) {
    /** Reacts to [target] with [emoji], or removes this account's reaction when [emoji] is null. */
    suspend fun react(
        target: MessageRow,
        emoji: String?,
    ): MessageActionResult = Messaging.protocolWork { actions.react(target, emoji) }

    /** Edits this account's own [target] to [body] (refused past 24 h). */
    suspend fun edit(
        target: MessageRow,
        body: String,
    ): MessageActionResult = Messaging.protocolWork { actions.edit(target, body) }

    /** Pins [target], or unpins it when [unpin]. */
    suspend fun pin(
        target: MessageRow,
        unpin: Boolean,
    ): MessageActionResult = Messaging.protocolWork { actions.pin(target, unpin) }

    /** Accept: conversation [id] leaves the requests and the held delivery receipts go out as one. */
    suspend fun accept(id: String): RequestActionResult = Messaging.protocolWork { requests.accept(id) }

    /** Block: PUT /accounts/blocks/{aci}, then the conversation is hidden and sending to [peerAci] is refused. */
    suspend fun block(peerAci: String): RequestActionResult = Messaging.storeWork { requests.block(peerAci) }

    /** Report: [block] plus a local report row ("Reported on this device and blocked"). */
    suspend fun report(peerAci: String): RequestActionResult = Messaging.storeWork { requests.report(peerAci) }

    /** Unblock: DELETE /accounts/blocks/{aci}, then the conversation shows again. */
    suspend fun unblock(peerAci: String): RequestActionResult = Messaging.storeWork { requests.unblock(peerAci) }

    /** GET /accounts/blocks and make the local flags match it both ways ([BlocksSync], every foreground). */
    suspend fun reconcileBlocks(): RequestActionResult = Messaging.storeWork { requests.reconcile() }

    /** Building one over the runtime's parts. */
    internal companion object {
        /** The actions over [messages] (already hopped onto msgr.db's writer) and [sender]. */
        fun build(
            messages: MessageStore,
            sender: ContentSender,
            selfAci: String,
            clock: () -> Long,
        ): ConversationActionsRuntime = ConversationActionsRuntime(
            MessageActions(messages, sender, selfAci, clock, MsgrLogger),
            MessageRequests(messages, sender, DefaultBlocksClient(MsgrHttp), clock, MsgrLogger),
        )
    }
}
