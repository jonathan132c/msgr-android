package app.msgr.android.notify

/** The verb a reaction notification uses (MSGR-5.25-ANDROID): liked, disliked, loves or a plain "reacted to". */
internal enum class ReactionVerb {
    /** A thumbs up: "<name> liked your message". */
    Liked,

    /** A thumbs down: "<name> disliked your message". */
    Disliked,

    /** A red heart: "<name> loves your message". */
    Loves,

    /** Any other emoji, or none: "<name> reacted to your message". */
    Reacted,
}

/**
 * Which [ReactionVerb] an emoji earns, kept free of Android types so the rule is a plain JVM test (ReactionCopyTest)
 * and the iOS twin (MSGR-5.26) can pin the same table. Matches are exact after dropping the variation selectors
 * (U+FE0E, U+FE0F: the quick bar sends a bare U+2764, an emoji keyboard U+2764 U+FE0F) and the skin-tone modifiers
 * (U+1F3FB..U+1F3FF: a toned thumb is still a thumb). Only the red heart is a "heart": the green heart, the broken
 * heart, the heart eyes and the ZWJ sequence U+2764 U+FE0F U+200D U+1F525 (heart on fire) are different emoji and fall
 * back to "reacted".
 */
internal object ReactionCopy {
    private const val THUMBS_UP = "👍"
    private const val THUMBS_DOWN = "👎"
    private const val RED_HEART = "❤"

    // U+FE0E text / U+FE0F emoji presentation selectors, spelled as escapes so editors, diffs and reviews show them.
    private const val VARIATION_SELECTOR_TEXT = '\uFE0E'
    private const val VARIATION_SELECTOR_EMOJI = '\uFE0F'
    private const val SKIN_TONE_FIRST = 0x1F3FB
    private const val SKIN_TONE_LAST = 0x1F3FF

    /** The verb for [emoji]; null or blank is [ReactionVerb.Reacted]. */
    fun verb(emoji: String?): ReactionVerb = when (emoji?.let(::base)) {
        THUMBS_UP -> ReactionVerb.Liked
        THUMBS_DOWN -> ReactionVerb.Disliked
        RED_HEART -> ReactionVerb.Loves
        else -> ReactionVerb.Reacted
    }

    private fun base(emoji: String): String {
        val kept = StringBuilder()
        emoji.codePoints().forEach { point ->
            val selector = point == VARIATION_SELECTOR_TEXT.code || point == VARIATION_SELECTOR_EMOJI.code
            if (!selector && point !in SKIN_TONE_FIRST..SKIN_TONE_LAST) kept.appendCodePoint(point)
        }
        return kept.toString()
    }
}
