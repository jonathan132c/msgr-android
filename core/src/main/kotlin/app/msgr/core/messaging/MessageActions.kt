package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.log.Logger

/** What a react, edit or pin from this device did (MSGR-5.6-ANDROID); a value carrying no content. */
sealed interface MessageActionResult {
    /** Applied here and handed to the sender; [sent] says whether the peer's devices got it. */
    data class Done(
        val sent: Boolean,
    ) : MessageActionResult

    /** The rules refused it ([reason]); nothing changed and nothing was sent. */
    data class Refused(
        val reason: DropReason,
    ) : MessageActionResult
}

/**
 * The send side of reactions, edits and pins (MSGR-5.6-ANDROID): each action runs through the SAME rule objects the
 * receiver applies to a peer's ([MessageMutations], [Pins]) — this account is just the actor — and only an action the
 * rules accept is sent, once, to the conversation's peer. Sent directly, not through the outbox: a lost reaction or
 * pin is re-done by the user, and none of them is a message row the outbox could retry.
 *
 * Nothing is sent to a blocked peer ([MessageSender] refuses it) or while the conversation is a message request.
 * Blocking; :app runs it under the protocol lock. Logs event names only.
 */
class MessageActions(
    private val messages: MessageStore,
    private val sender: ContentSender,
    private val selfAci: String,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    private val mutations = MessageMutations(messages, clock, logger)
    private val pins = Pins(messages, clock, logger)

    /**
     * Reacts to [target] with [emoji]; null removes this account's reaction. A removal names the emoji it removes (the
     * document's `emoji` must not be empty), so with no reaction of this account there is nothing to send.
     */
    fun react(
        target: MessageRow,
        emoji: String?,
    ): MessageActionResult {
        val removing =
            emoji ?: messages.reactions(listOf(target.id))[target.id]?.firstOrNull { it.authorAci == selfAci }?.emoji
                ?: return MessageActionResult.Done(sent = false)
        val reaction = Content.Reaction(target.sentAt, target.senderAci, removing, remove = emoji == null)
        // detectChange = false: this account's own reaction never notifies, so its previous emoji is not read.
        val applied = mutations.applyReaction(target.conversationId, selfAci, reaction, detectChange = false)
        return when (applied) {
            is MutationResult.Dropped -> MessageActionResult.Refused(applied.reason)
            is MutationResult.Applied, is MutationResult.Reacted -> send(target.conversationId, reaction)
        }
    }

    /** Edits this account's own [target] to [body]: the author and 24 h rules first. */
    fun edit(
        target: MessageRow,
        body: String,
    ): MessageActionResult = when (val applied = mutations.applyEdit(target, selfAci, body)) {
        is MutationResult.Dropped -> MessageActionResult.Refused(applied.reason)
        is MutationResult.Applied, is MutationResult.Reacted ->
            send(target.conversationId, Content.Edit(target.sentAt, body))
    }

    /** Pins [target] (evicting the oldest past three), or unpins it when [unpin]. */
    fun pin(
        target: MessageRow,
        unpin: Boolean,
    ): MessageActionResult {
        val pin = Content.Pin(target.sentAt, target.senderAci, unpin)
        return when (val applied = pins.apply(target.conversationId, pin)) {
            is MutationResult.Dropped -> MessageActionResult.Refused(applied.reason)
            is MutationResult.Applied, is MutationResult.Reacted -> send(target.conversationId, pin)
        }
    }

    private fun send(
        conversationId: String,
        content: Content,
    ): MessageActionResult {
        val conversation = messages.conversation(conversationId)
        val peer = conversation?.peerAci
        if (peer == null || MessageRequests.isSilenced(conversation)) return MessageActionResult.Done(sent = false)
        val result = sender.send(peer, content, clock())
        if (result != SendResult.Sent) logger?.warn(TAG, "action_send_failed")
        return MessageActionResult.Done(sent = result == SendResult.Sent)
    }

    private companion object {
        const val TAG = "msgr.actions"
    }
}
