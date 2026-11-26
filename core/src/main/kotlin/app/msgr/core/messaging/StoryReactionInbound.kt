package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import java.util.UUID

/**
 * The receive half of a story reaction (MSGR-23.5-ANDROID), split out of [MessageReceiver]: a `reaction` with
 * `story: true` names a STORY, so it NEVER attaches to a message row or the reactions table. When it names this
 * account's own story ([selfAci] is `targetAuthorAci`) it becomes ONE [MessageKind.StoryReaction] row — "<Name>
 * reacted ❤️ to your story" — in the reactor's 1:1 conversation, committed with the envelope's guid; anything else
 * (another author's story, a removal, which stories do not have) is [ReceiveResult.Dropped] with nothing stored.
 */
internal class StoryReactionInbound(
    private val messages: MessageStore,
    private val selfAci: String,
    private val logger: Logger?,
) {
    /** Applies [reaction] from [source], decrypted at [now] from the envelope [guid]. */
    fun apply(
        source: String,
        reaction: Content.Reaction,
        now: Long,
        guid: String,
    ): ReceiveResult {
        if (reaction.targetAuthorAci != selfAci || reaction.remove) {
            logger?.warn(TAG, "story_reaction_not_own_story_dropped")
            return ReceiveResult.Dropped
        }
        // Like a text: a reactor with no conversation yet (a fellow group member) opens one as a message request.
        val conversation = messages.directConversation(source, now, request = true)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = source,
                sentAt = reaction.timestamp ?: now,
                receivedAt = now,
                body = reaction.emoji,
                status = MessageStatus.Delivered,
                kind = MessageKind.StoryReaction,
            )
        val stored = messages.insertMessage(row, incoming = true, envelopeGuid = guid)
        return if (stored) ReceiveResult.Stored(row.id, startedCountdown = false) else ReceiveResult.Duplicate
    }

    private companion object {
        const val TAG = "msgr.receiver"
    }
}
