package app.msgr.core.conversation

import app.msgr.core.content.LinkPreview
import java.util.Locale

/**
 * Which link a preview may describe (MSGR-5.12-ANDROID), on both sides of the wire, built on the ONE link rule
 * ([MessageLinks.find]) so a preview never names anything the body would not show as a link — a body carrying Bidi
 * controls has no links, so it has no preview either.
 *
 * - Sending: [firstHttpsUrl] is the link the composer offers "Generate preview" for: the first link of the draft whose
 *   destination is https (plain http is never previewed).
 * - Receiving: [matchesBody] is the gate a received preview passes before it is stored: its url must be EXACTLY one of
 *   the body's link destinations (same characters, same case), so a sender cannot attach a card for a site the text
 *   never names.
 */
object LinkPreviews {
    /** The first https link in [body], exactly as typed, or null when there is none. */
    fun firstHttpsUrl(body: String): String? = MessageLinks.find(body)
        .map { it.url }
        .firstOrNull { LinkPreview.isHttps(it) && it.length <= LinkPreview.MAX_URL_CHARS }

    /** True when [url] is, character for character, one of [body]'s link destinations and is https. */
    fun matchesBody(
        body: String,
        url: String,
    ): Boolean = LinkPreview.isHttps(url) && MessageLinks.find(body).any { it.url == url }

    /**
     * The host a preview card shows for [url] (lowercased, without a port), or null when it has none. Display only:
     * opening the card goes through [MessageLinks.openTarget] with the full url.
     */
    fun hostOf(url: String): String? {
        val start = url.indexOf("://").takeIf { it > 0 }?.plus(SCHEME_SEPARATOR.length) ?: return null
        val end = url.indexOfAny(AUTHORITY_END, start).let { if (it < 0) url.length else it }
        return url.substring(start, end).lowercase(Locale.ROOT).takeIf { it.isNotEmpty() && '@' !in it }
    }

    private const val SCHEME_SEPARATOR = "://"
    private val AUTHORITY_END = charArrayOf('/', '?', '#', ':')
}
