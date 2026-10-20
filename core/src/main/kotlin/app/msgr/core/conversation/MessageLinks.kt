package app.msgr.core.conversation

/** One link inside a message body: [url] is exactly `body.substring(start, end)`, never rewritten. */
data class LinkSpan(
    val start: Int,
    val end: Int,
    val url: String,
)

/**
 * The links in a text message (MSGR-5.10-ANDROID). Pure JVM, so link parsing tests run without an emulator, and the
 * one rule iOS (MSGR-5.11-IOS) mirrors for the same destination boundaries.
 *
 * Accept-only and strict: a link starts with `http://` or `https://` (any case) at the start of the body, after
 * whitespace or after an opening bracket or quote; its host is non-empty (letters — non-ASCII too, for IDN hosts —
 * digits, `-` and `.`), optionally a port, then a path, query or fragment of legal URL characters up to whitespace.
 * Trailing sentence punctuation (`. , ! ? ; : …` and quotes) and closing brackets without a matching opening one
 * inside the link stay outside it. Every other scheme (javascript:, data:, file:, intent:, app schemes),
 * scheme-relative `//host`, bare `www.` names and userinfo (`https://user@host`) are never links. Nothing is
 * normalized or fetched: the destination is the exact substring the sender typed.
 */
object MessageLinks {
    private val SCHEMES = listOf("https://", "http://")

    /** What may sit right before a link's scheme (besides the start of the body and whitespace). */
    private const val OPENERS = "([{<\"'«“‘"

    /** Characters a link never contains: they end it. */
    private const val NOT_URL = "<>\"`{}|\\^"

    /** Trimmed off a link's end: they close the sentence, not the URL. */
    private const val TRAILING = ".,!?;:…'’”"

    /**
     * Bidi format characters (ALM U+061C, LRM/RLM, the embeddings and overrides U+202A-202E, the isolates
     * U+2066-2069) — exactly Unicode's Bidi_Control property. Around a link they reorder how it is DRAWN, so the
     * screen could read one host while the span opens another; a body carrying any of them has no links at all.
     */
    private val BIDI_CONTROLS: Set<Char> =
        (listOf(0x061C, 0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069)).map { Char(it) }.toSet()

    /** What trimming may drop from a link's end: sentence punctuation and closing brackets. */
    private const val TRIMMABLE = "$TRAILING)]"

    /** Every link in [body], in order. Linear in the body's length: a received message is parsed on the UI thread. */
    fun find(body: String): List<LinkSpan> {
        if (body.any { it in BIDI_CONTROLS }) return emptyList()
        val spans = mutableListOf<LinkSpan>()
        var index = 0
        while (index < body.length) {
            val start = nextSchemeStart(body, index) ?: break
            val match = matchAt(body, start)
            if (match != null) {
                spans += match
                index = match.end
            } else {
                index = start + 1
            }
        }
        return spans
    }

    /**
     * Whether [url] is, in its entirety, one link [find] would produce — the check the app repeats at the moment of
     * opening, so nothing but an http(s) destination ever reaches the system browser.
     */
    fun isOpenable(url: String): Boolean {
        val only = find(url).singleOrNull() ?: return false
        return only.start == 0 && only.end == url.length
    }

    /**
     * What to hand the system browser for [url]: null unless [isOpenable], else [url] with ONLY its scheme lowercased.
     * Android matches intent-filter schemes case-sensitively, so a typed `HTTPS://` would miss every browser (and reach
     * an app registering the case variant); host, path, query and fragment stay byte for byte.
     */
    fun openTarget(url: String): String? {
        if (!isOpenable(url)) return null
        val scheme = SCHEMES.first { url.startsWith(it, ignoreCase = true) }
        return scheme + url.substring(scheme.length)
    }

    /** The index of the next `http(s)://` at a link boundary from [from], or null. */
    private fun nextSchemeStart(
        body: String,
        from: Int,
    ): Int? {
        var index = from
        while (true) {
            val start = body.indexOf("http", index, ignoreCase = true)
            if (start < 0 || isLinkStart(body, start)) return start.takeIf { it >= 0 }
            index = start + 1
        }
    }

    /** An `http://` or `https://` (any case) at [start], at the start of the body or after a space or opener. */
    private fun isLinkStart(
        body: String,
        start: Int,
    ): Boolean {
        val scheme = SCHEMES.any { body.startsWith(it, start, ignoreCase = true) }
        val boundary = start == 0 || body[start - 1].isWhitespace() || body[start - 1] in OPENERS
        return scheme && boundary
    }

    // detekt ReturnCount: each shape check refuses early; text that fails any of them is simply not a link.
    @Suppress("ReturnCount")
    private fun matchAt(
        body: String,
        start: Int,
    ): LinkSpan? {
        val scheme = SCHEMES.first { body.startsWith(it, start, ignoreCase = true) }
        val hostStart = start + scheme.length
        val hostEnd = skip(body, hostStart, ::isHostChar)
        if (hostEnd == hostStart || !body[hostStart].isLetterOrDigit()) return null
        val authorityEnd =
            if (body.startsWith(":", hostEnd) && body.getOrNull(hostEnd + 1)?.isDigit() == true) {
                skip(body, hostEnd + 1, Char::isDigit)
            } else {
                hostEnd
            }
        // Scheme, host and port hold no bracket, so whatever follows the authority keeps the link only when it is a
        // real path, query or fragment. Decide that BEFORE scanning the rest of the run: a run of trimmable characters
        // (punctuation, closers) that ends the URL text is dropped whole; anything else must start with "/", "?" or
        // "#". Anything else straight after the host (userinfo's "@", "_", a stray ":") is not a link: the text would
        // show one host and open another. Refusing here costs only the trimmable run, never the whole URL-char run,
        // so a body of repeated rejected candidates stays linear.
        val tail = skip(body, authorityEnd) { it in TRIMMABLE }
        val onlyTrimmable = tail == body.length || !isUrlChar(body[tail])
        // With a real tail the whole host survives trimming, so its last character is checked before the scan too.
        if (!onlyTrimmable && (body[authorityEnd] !in "/?#" || !body[hostEnd - 1].isLetterOrDigit())) return null
        val end = trimEnd(body, start, if (onlyTrimmable) tail else skip(body, tail, ::isUrlChar))
        // Trimming may have eaten into the host ("https://ex.ample." loses the dot); a host must survive it.
        if (end <= hostStart || !body[minOf(end, hostEnd) - 1].isLetterOrDigit()) return null
        return LinkSpan(start, end, body.substring(start, end))
    }

    /**
     * [end] moved back past trailing punctuation and closing brackets the link does not open. The bracket balance is
     * counted once and updated per dropped character, so trimming is linear however many closers trail the link.
     */
    private fun trimEnd(
        body: String,
        start: Int,
        end: Int,
    ): Int {
        val span = start until end
        // Opens minus closes inside the candidate; negative means a trailing closer has no opener.
        var parens = span.count { body[it] == '(' } - span.count { body[it] == ')' }
        var squares = span.count { body[it] == '[' } - span.count { body[it] == ']' }
        var stop = end
        while (stop > start) {
            val last = body[stop - 1]
            val unbalanced = (last == ')' && parens < 0) || (last == ']' && squares < 0)
            if (last !in TRAILING && !unbalanced) break
            stop--
            if (last == ')') parens++
            if (last == ']') squares++
        }
        return stop
    }

    /** The first index from [from] whose character is not [accept]ed (or the body's length). */
    private fun skip(
        body: String,
        from: Int,
        accept: (Char) -> Boolean,
    ): Int {
        var index = from
        while (index < body.length && accept(body[index])) index++
        return index
    }

    private fun isHostChar(c: Char): Boolean = c.isLetterOrDigit() || c == '-' || c == '.'

    private fun isUrlChar(c: Char): Boolean = !c.isWhitespace() && !c.isISOControl() && c !in NOT_URL
}
