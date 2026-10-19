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

    /** Every link in [body], in order. */
    fun find(body: String): List<LinkSpan> {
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
        val end = trimEnd(body, start, skip(body, authorityEnd, ::isUrlChar))
        // Anything but a path, query or fragment straight after the host (userinfo's "@", "_", a stray ":") is not a
        // link: the text would show one host and open another.
        if (end > authorityEnd && body[authorityEnd] !in "/?#") return null
        // Trimming may have eaten into the host ("https://ex.ample." loses the dot); a host must survive it.
        if (end <= hostStart || !body[minOf(end, hostEnd) - 1].isLetterOrDigit()) return null
        return LinkSpan(start, end, body.substring(start, end))
    }

    /** [end] moved back past trailing punctuation and closing brackets the link does not open. */
    private fun trimEnd(
        body: String,
        start: Int,
        end: Int,
    ): Int {
        var stop = end
        while (stop > start) {
            val last = body[stop - 1]
            val unbalanced =
                (last == ')' && unbalancedClose(body, start, stop, '(', ')')) ||
                    (last == ']' && unbalancedClose(body, start, stop, '[', ']'))
            if (last in TRAILING || unbalanced) stop-- else break
        }
        return stop
    }

    private fun unbalancedClose(
        body: String,
        start: Int,
        end: Int,
        open: Char,
        close: Char,
    ): Boolean {
        var opens = 0
        var closes = 0
        for (i in start until end) {
            when (body[i]) {
                open -> opens++
                close -> closes++
            }
        }
        return closes > opens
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
