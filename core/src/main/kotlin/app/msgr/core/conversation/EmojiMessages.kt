package app.msgr.core.conversation

import app.msgr.core.messaging.StoryReactionEmoji

/**
 * The ONE emoji-only rule for a text message's body (MSGR-5.21-ANDROID): a body made only of emoji, counted as
 * extended grapheme clusters (UAX #29 via `\X`, the mechanism [StoryReactionEmoji] already relies on), so a ZWJ
 * sequence such as a family, a skin-tone variant, a VS16 heart, a flag pair or a keycap is ONE emoji. Whitespace
 * between emoji is allowed; any other cluster — a letter, a bare digit, punctuation — makes the message regular. Each
 * cluster is classified by [StoryReactionEmoji.isValid], so the app keeps one definition of "an emoji". Pure JVM, so
 * it tests without an emulator.
 */
object EmojiMessages {
    /** One or two emoji render large and without a bubble; three or more stay in the regular bubble. */
    const val LARGE_MAX = 2

    private val GRAPHEME = Regex("\\X")

    /**
     * How many emoji [body] holds when it is emoji only (whitespace allowed between them), else null — also for a
     * null, empty or whitespace-only body.
     */
    fun emojiCount(body: String?): Int? = count(body, stopAfter = Int.MAX_VALUE)

    /** True when [body] is emoji only and holds 1 to [LARGE_MAX] of them. */
    fun isLarge(body: String?): Boolean = count(body, stopAfter = LARGE_MAX + 1) in 1..LARGE_MAX

    /** Counts emoji clusters, giving up (null) at the first other non-whitespace one and stopping past [stopAfter]. */
    private fun count(
        body: String?,
        stopAfter: Int,
    ): Int? {
        var emoji = 0
        // Lazy, so the scan ends at the first other cluster or once [stopAfter] emoji were seen.
        val allEmoji =
            GRAPHEME.findAll(body.orEmpty())
                .map { it.value }
                .filterNot { it.isBlank() }
                .take(stopAfter)
                .all { cluster -> StoryReactionEmoji.isValid(cluster).also { if (it) emoji++ } }
        return emoji.takeIf { allEmoji && it > 0 }
    }
}
