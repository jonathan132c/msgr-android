package app.msgr.core.stories

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRequests
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.SendResult
import app.msgr.core.messaging.StoryQuotes
import java.util.UUID

/** What a story reply or reaction from the viewer did (MSGR-23.5-ANDROID); a value carrying no content. */
sealed interface StoryReplyResult {
    /** Queued (a reply, sent by the outbox) or sent (a reaction); [messageId] is the row this device stored. */
    data class Done(
        val messageId: String,
    ) : StoryReplyResult

    /**
     * Nothing was stored or sent: a blank reply, the account's own story, a request or blocked author, or — for a
     * reaction — the relay refused it ([send] says how).
     */
    data class Refused(
        val send: SendResult? = null,
    ) : StoryReplyResult
}

/**
 * The story viewer's two sends (MSGR-23.5-ANDROID), and the privacy rule they exist to keep: a reply or reaction is
 * ONE 1:1 document to the story's AUTHOR — for a group story too, never the group's sender-key path or any other
 * recipient — and only on an explicit Send or React (viewing sends nothing; [StoryViewer] only marks viewed).
 *
 * - [reply] stores one outgoing text in the author's direct conversation (created, never a request, when a fellow group
 *   member has none yet) with its [app.msgr.core.messaging.StoredStoryQuote] resolved against the story now, and the
 *   [Outbox] sends it with `storyContext` on every attempt and retry;
 * - [react] sends one `reaction` with `story: true` to the author's aci only, then stores this account's
 *   [MessageKind.StoryReaction] row ("You reacted ❤️ to <Name>'s story") under the conversation's disappearing-message
 *   timer, like the reply ([ExpiryRules.outgoing]) — no message row is its target.
 *
 * A request or blocked author ([MessageRequests.isSilenced]) gets nothing, like every other send. :app checks the
 * changed-safety-number gate first, as for the composer. Blocking; :app runs [react] under the protocol lock (it sends)
 * and [reply] as store-only work (it only queues). Logs event names only.
 */
// detekt LongParameterList: each collaborator is a seam the tests replace. ReturnCount: guard clauses, each a typed
// refusal, before the one send.
@Suppress("LongParameterList", "ReturnCount")
class StoryReplies(
    private val messages: MessageStore,
    private val outbox: Outbox,
    private val sender: ContentSender,
    private val stories: StoryStore,
    private val selfAci: String,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** Queues [body] as a private reply to [story]. */
    fun reply(
        story: StoryIdentity,
        body: String,
    ): StoryReplyResult {
        val text = body.trim()
        if (text.isEmpty()) return StoryReplyResult.Refused()
        val conversation = authorConversation(story) ?: return StoryReplyResult.Refused()
        val quote = StoryQuotes.of(story.authorAci, story.timestamp, stories.find(story.authorAci, story.timestamp))
        return StoryReplyResult.Done(outbox.enqueueStoryReply(conversation.id, text, quote).id)
    }

    /** Sends [emoji] as a private reaction to [story], and stores this account's own row once it went out. */
    fun react(
        story: StoryIdentity,
        emoji: String,
    ): StoryReplyResult {
        if (emoji.isEmpty()) return StoryReplyResult.Refused()
        val conversation = authorConversation(story) ?: return StoryReplyResult.Refused()
        val now = clock()
        val reaction = Content.Reaction(story.timestamp, story.authorAci, emoji, story = true, timestamp = now)
        val result = sender.send(story.authorAci, reaction, now)
        if (result != SendResult.Sent) {
            logger?.warn(TAG, "story_reaction_send_failed")
            return StoryReplyResult.Refused(result)
        }
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = selfAci,
                sentAt = now,
                body = emoji,
                status = MessageStatus.Sent,
                kind = MessageKind.StoryReaction,
            ).let { ExpiryRules.outgoing(it, conversation.expireTimerSeconds) }
        messages.insertMessage(row, incoming = false)
        return StoryReplyResult.Done(row.id)
    }

    /**
     * The author's 1:1 conversation — found, or opened as this account's own (not a request) — or null when the story
     * is this account's own, or the author is a request or blocked.
     */
    private fun authorConversation(story: StoryIdentity): ConversationRow? {
        if (story.authorAci == selfAci) return null
        val conversation =
            messages.findDirectConversation(story.authorAci) ?: messages.directConversation(story.authorAci, clock())
        if (MessageRequests.isSilenced(conversation)) {
            logger?.warn(TAG, "story_reply_author_silenced")
            return null
        }
        return conversation
    }

    private companion object {
        const val TAG = "msgr.stories"
    }
}
