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
 * What a story reaction's `emoji` may be (MSGR-23.5-ANDROID): an ALLOWLIST, so a peer cannot put a sentence, a letter,
 * a digit, a bidi control, an invisible character or a stack of combining marks into the app's own "<Name> reacted …
 * to your story" row. Exactly ONE extended grapheme cluster (UAX #29 via `\X`) of at most [MAX_POINTS] code points that
 * is a keycap (`0-9 # *`, optional VS16, U+20E3), a regional-indicator flag pair, or starts with a pictographic code
 * point and is otherwise built only from pictographs, ZWJ, VS15/VS16, skin-tone modifiers and tag characters. Pure
 * JVM: hand-built pictographic ranges, since `Character.isEmoji` is JDK 21 only.
 */
object StoryReactionEmoji {
    private val GRAPHEME = Regex("\\X")
    private const val MAX_POINTS = 16
    private const val MAX_CHARS = MAX_POINTS * 2
    private const val ZWJ = 0x200D
    private const val VS15 = 0xFE0E
    private const val VS16 = 0xFE0F
    private const val KEYCAP = 0x20E3
    private val SKIN_TONES = 0x1F3FB..0x1F3FF
    private val TAGS = 0xE0020..0xE007F
    private val REGIONAL = 0x1F1E6..0x1F1FF
    private val KEYCAP_BASES = setOf('#'.code, '*'.code) + ('0'.code..'9'.code)
    private val PICTOGRAPHIC_RANGES =
        listOf(
            0x1F300..0x1FAFF, 0x2600..0x27BF, 0x2B00..0x2BFF, 0x2190..0x21FF, 0x2300..0x23FF, 0x25A0..0x25FF,
            0x2934..0x2935, 0x1F000..0x1F0FF, 0x1F170..0x1F171, 0x1F17E..0x1F17F, 0x1F18E..0x1F18E,
            0x1F191..0x1F19A, 0x1F201..0x1F202, 0x1F21A..0x1F21A, 0x1F22F..0x1F22F, 0x1F232..0x1F23A,
            0x1F250..0x1F251,
        )
    private val PICTOGRAPHIC_POINTS =
        setOf(0x00A9, 0x00AE, 0x203C, 0x2049, 0x2122, 0x2139, 0x3030, 0x303D, 0x3297, 0x3299)

    /** True when [emoji] is one allowlisted emoji grapheme. */
    fun isValid(emoji: String): Boolean {
        // Both caps run before the `\X` regex, so an oversized string never reaches it.
        val points = if (emoji.length in 1..MAX_CHARS) emoji.codePoints().toArray() else IntArray(0)
        val shaped =
            points.size in 1..MAX_POINTS && (isKeycap(points) || isFlag(points) || isPictographicSequence(points))
        return shaped && GRAPHEME.findAll(emoji).count() == 1
    }

    private fun isKeycap(points: IntArray): Boolean {
        val tail = points.drop(1)
        return points[0] in KEYCAP_BASES && (tail == listOf(KEYCAP) || tail == listOf(VS16, KEYCAP))
    }

    private fun isFlag(points: IntArray): Boolean = points.size == 2 && points.all { it in REGIONAL }

    private fun isPictographicSequence(points: IntArray): Boolean = isPictographic(points[0]) &&
        points.all { isPictographic(it) || it == ZWJ || it == VS15 || it == VS16 || it in SKIN_TONES || it in TAGS }

    private fun isPictographic(point: Int): Boolean {
        val inRange = PICTOGRAPHIC_RANGES.any { point in it }
        return inRange || point in PICTOGRAPHIC_POINTS
    }
}
