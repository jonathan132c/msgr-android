package app.msgr.android.ui.conversation

/** The reaction bar's six quick emoji, then the full picker's set (MSGR-5.6-ANDROID). */
internal object Reactions {
    /** 👍 ❤ 😂 😮 😢 🙏 — the bar's quick reactions. */
    val QUICK: List<String> =
        listOf("👍", "❤", "😂", "😮", "😢", "🙏")

    /** The full picker: the quick six first, then a fixed set of common emoji. */
    val ALL: List<String> =
        QUICK +
            listOf(
                0x1F600, 0x1F601, 0x1F60D, 0x1F618, 0x1F60E, 0x1F914, 0x1F644, 0x1F62C, 0x1F634, 0x1F92F,
                0x1F973, 0x1F631, 0x1F621, 0x1F62D, 0x1F44F, 0x1F64C, 0x1F44E, 0x1F44C, 0x270C, 0x1F91D,
                0x1F4AA, 0x1F525, 0x2728, 0x1F389, 0x1F4AF, 0x2705, 0x274C, 0x1F440, 0x1F49A, 0x1F494,
            ).map { String(Character.toChars(it)) }
}
