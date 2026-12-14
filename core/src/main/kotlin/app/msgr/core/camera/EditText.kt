package app.msgr.core.camera

/** The fonts a text item can be set in, by identity (MSGR-31.23-ANDROID): :app maps each to its bundled typeface. */
enum class TextFont {
    /** The app's display face (Bricolage Grotesque 700), the same face as the display type style. */
    Display,
}

/**
 * The sizing and length rules of a text item (MSGR-31.23-ANDROID). The CameraSend artboard draws only the "Aa" tool
 * chip, not a text item, so these values are DERIVED from the ticket (a drag, a pinch resize, a text of a few words)
 * rather than read off the design; they live here, once, so the preview, the burn-in and the tests share them.
 */
// detekt MagicNumber: the numbers ARE the data of these constants.
@Suppress("MagicNumber")
object TextSizing {
    /** The glyph height at scale 1, as a fraction of the source photo's SHORT edge, so text looks alike at any size. */
    const val BASE_FRACTION = 0.06f

    /** The smallest and largest pinch scale; the bounds themselves are accepted, anything beyond is clamped. */
    const val MIN_SCALE = 0.5f
    const val MAX_SCALE = 4f

    /** The longest text of one item, in characters. */
    const val MAX_TEXT_CHARS = 80

    /**
     * The widest a text item's one line may be, as a fraction of the output's width: a longer or larger item is drawn
     * smaller until it fits, so it can always be dragged fully onto the photo instead of running off its edges.
     */
    const val MAX_WIDTH_FRACTION = 0.92f

    /**
     * [text] cut to at most [MAX_TEXT_CHARS] UTF-16 units, never between the halves of a surrogate pair (the pair is
     * dropped whole). Callers check blankness on THIS result: a text blank within the limit is blank as an item.
     */
    fun clip(text: String): String {
        if (text.length <= MAX_TEXT_CHARS) return text
        val end = if (Character.isHighSurrogate(text[MAX_TEXT_CHARS - 1])) MAX_TEXT_CHARS - 1 else MAX_TEXT_CHARS
        return text.substring(0, end)
    }
}
