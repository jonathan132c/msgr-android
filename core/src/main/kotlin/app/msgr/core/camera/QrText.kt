package app.msgr.core.camera

/**
 * A non-msgr QR code's text made safe to show and copy (MSGR-11.222-ANDROID): the camera's chip draws it and Copy puts
 * it on the clipboard, so bidi controls (which can reorder what the eye reads, e.g. a URL's host) and other control
 * characters are replaced by U+FFFD — visibly there, never acting. Pure, so it tests on the JVM. Code points are
 * written as numbers, never as the invisible characters themselves.
 */
object QrText {
    /** What a neutralised control character becomes: U+FFFD REPLACEMENT CHARACTER. */
    val REPLACEMENT: Char = Char(0xFFFD)

    /**
     * [text] with every bidi control (U+061C, U+200E, U+200F, U+202A..U+202E, U+2066..U+2069) and every C0/C1 control
     * and DEL replaced by [REPLACEMENT]. Line breaks and tabs (TAB, LF, CR, U+2028, U+2029) are kept, so a copied
     * multi-line payload (a contact card, a Wi-Fi code) keeps its lines.
     */
    fun neutralise(text: String): String = buildString(text.length) {
        text.forEach { c -> append(if (c.code in LINE_BREAKS_AND_TABS || !isControl(c)) c else REPLACEMENT) }
    }

    /** [neutralise], with line breaks and tabs also turned into spaces: the chip's one-line label. */
    fun singleLine(text: String): String = buildString(text.length) {
        neutralise(text).forEach { c -> append(if (c.code in LINE_BREAKS_AND_TABS) ' ' else c) }
    }

    private fun isControl(c: Char): Boolean = c.code < C0_END || c.code in DEL..C1_END || c.code in BIDI_CONTROLS

    private const val C0_END = 0x20
    private const val DEL = 0x7F
    private const val C1_END = 0x9F

    /** TAB, LF, CR, LINE SEPARATOR, PARAGRAPH SEPARATOR. */
    private val LINE_BREAKS_AND_TABS = setOf(0x09, 0x0A, 0x0D, 0x2028, 0x2029)

    /** ALM, LRM, RLM, the embeddings/overrides LRE..RLO and the isolates LRI..PDI. */
    private val BIDI_CONTROLS = setOf(0x061C, 0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069)
}
