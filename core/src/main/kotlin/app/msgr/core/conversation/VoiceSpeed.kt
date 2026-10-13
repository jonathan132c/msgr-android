package app.msgr.core.conversation

/** The middle step of the cycle; named because detekt treats 1.5 as a magic number. */
private const val ONE_AND_A_HALF = 1.5f

/**
 * A voice note's playback speed (MSGR-5.4-ANDROID): tapping the speed label cycles 1x → 1.5x → 2x → 1x. [label] is
 * what the bubble shows after the duration ("0:03 · 1x"); [factor] is what the player is set to. Pure so the cycle is
 * a JVM test.
 */
enum class VoiceSpeed(
    val factor: Float,
    val label: String,
) {
    Normal(1f, "1x"),
    Faster(ONE_AND_A_HALF, "1.5x"),
    Fastest(2f, "2x"),
    ;

    /** The speed one tap on the label moves to. */
    fun next(): VoiceSpeed = entries[(ordinal + 1) % entries.size]
}
