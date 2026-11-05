package app.msgr.core.profile

/**
 * The ONE nickname rule (MSGR-18.4-ANDROID), shared by the nickname sheet's field, the save path and the
 * `nicknameSync` codec: a nickname is 1 to [MAX_CHARS] user-perceived characters (extended grapheme clusters, so an
 * emoji, a flag or a letter with a combining accent counts once) after trimming leading and trailing whitespace, and
 * "" means "no nickname". Pure JVM, so the same rule is unit-tested here and runs unchanged on the device.
 */
object NicknameRules {
    /** The longest nickname, in user-perceived characters. */
    const val MAX_CHARS = 32

    /** Extended grapheme clusters (UAX #29), as java.util.regex and Android's ICU regex both read `\X`. */
    private val GRAPHEME = Regex("\\X")

    /** How many user-perceived characters [text] holds, as it is (no trimming). */
    fun length(text: String): Int = GRAPHEME.findAll(text).count()

    /**
     * [text] cut to its first [MAX_CHARS] user-perceived characters: what the field keeps when more is typed or
     * pasted, so the field never holds a 33rd character and a grapheme is never split in half.
     */
    fun clamp(text: String): String {
        // Fewer UTF-16 chars than the limit can never be more graphemes than it.
        val cut = if (text.length <= MAX_CHARS) null else GRAPHEME.findAll(text).take(MAX_CHARS).last().range.last
        return if (cut == null) text else text.substring(0, cut + 1)
    }

    /**
     * The nickname [input] stands for: trimmed, "" for blank input (a removal), or null when it is longer than
     * [MAX_CHARS] user-perceived characters after trimming.
     */
    fun normalize(input: String): String? {
        val trimmed = input.trim()
        return trimmed.takeIf { length(it) <= MAX_CHARS }
    }

    /** True when [nickname] is a valid stored or synced value: "" (removed) or an already-trimmed 1..32 nickname. */
    fun isValid(nickname: String): Boolean = nickname == nickname.trim() && length(nickname) <= MAX_CHARS

    /**
     * True when the sheet's Save is enabled for field text [input] while [current] (null: none) is set: the trimmed
     * text is non-empty and differs from the current nickname.
     */
    fun canSave(
        input: String,
        current: String?,
    ): Boolean {
        val nickname = normalize(input)
        return !nickname.isNullOrEmpty() && nickname != current.orEmpty()
    }
}
