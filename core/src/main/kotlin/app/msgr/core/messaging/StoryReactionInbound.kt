package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import app.msgr.core.stories.StoredStory
import java.util.UUID

/**
 * The receive half of a story reaction (MSGR-23.5-ANDROID), split out of [MessageReceiver]: a `reaction` with
 * `story: true` names a STORY, so it NEVER attaches to a message row or the reactions table. When it names a story
 * this account holds as its own ([selfAci] is `targetAuthorAci` and [ownStory] finds `targetTimestamp`) and its emoji
 * is one emoji ([StoryReactionEmoji.isValid]), it becomes ONE [MessageKind.StoryReaction] row — "<Name> reacted ❤️ to
 * your story" — in the reactor's 1:1 conversation, committed with the envelope's guid under that conversation's
 * disappearing-message timer ([ExpiryRules.incoming]); anything else (another author's story, a story this account
 * does not hold, free text, a removal, which stories do not have) is [ReceiveResult.Dropped] with nothing stored.
 */
internal class StoryReactionInbound(
    private val messages: MessageStore,
    private val selfAci: String,
    private val ownStory: (authorAci: String, timestamp: Long) -> StoredStory?,
    private val logger: Logger?,
) {
    /** Applies [reaction] from [source], decrypted at [now] from the envelope [guid]. */
    fun apply(
        source: String,
        reaction: Content.Reaction,
        now: Long,
        guid: String,
    ): ReceiveResult {
        val dropped =
            when {
                reaction.targetAuthorAci != selfAci || reaction.remove -> "story_reaction_not_own_story_dropped"
                ownStory(selfAci, reaction.targetTimestamp) == null -> "story_reaction_unknown_story_dropped"
                !StoryReactionEmoji.isValid(reaction.emoji) -> "story_reaction_not_emoji_dropped"
                else -> null
            }
        if (dropped != null) {
            logger?.warn(TAG, dropped)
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
            ).let { ExpiryRules.incoming(it, conversation.expireTimerSeconds) }
        val stored = messages.insertMessage(row, incoming = true, envelopeGuid = guid)
        return if (stored) ReceiveResult.Stored(row.id, startedCountdown = false) else ReceiveResult.Duplicate
    }

    private companion object {
        const val TAG = "msgr.receiver"
    }
}

/**
 * What a story reaction's `emoji` may be (MSGR-23.5-ANDROID): exactly ONE user-perceived character (an extended
 * grapheme cluster, UAX #29 via `\X`) that is not a letter, whitespace or control character and not a lone ASCII
 * character — so a peer cannot put a sentence, a letter or a digit into the app's own "<Name> reacted … to your
 * story" row.
 */
object StoryReactionEmoji {
    private val GRAPHEME = Regex("\\X")
    private const val ASCII_END = 0x80

    /** True when [emoji] is one emoji-like grapheme. */
    fun isValid(emoji: String): Boolean {
        val points = emoji.codePoints().toArray()
        return GRAPHEME.findAll(emoji).count() == 1 &&
            !(points.size == 1 && points[0] < ASCII_END) &&
            points.none { Character.isLetter(it) || Character.isWhitespace(it) || Character.isISOControl(it) }
    }
}
