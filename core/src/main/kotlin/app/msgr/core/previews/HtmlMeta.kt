package app.msgr.core.previews

import app.msgr.core.content.LinkPreview

/** What a page says about itself: inert plain-text [title] and [description], and the raw og:image [imageUrl]. */
data class PageMeta(
    val title: String?,
    val description: String?,
    val imageUrl: String?,
) {
    /** Presence flags only: page text is message content once it is sent, and never reaches a log. */
    override fun toString(): String {
        val parts = "title=${title != null}, description=${description != null}, image=${imageUrl != null}"
        return "PageMeta($parts)"
    }
}

/**
 * Reads a page's preview metadata (MSGR-5.12-ANDROID) — `og:title` else `<title>`, `og:description` else
 * `<meta name="description">`, and `og:image` — from at most [LinkPreviewFetcher.MAX_HTML_BYTES] of HTML, treating
 * the HTML as INERT TEXT: no parser, no DOM, no WebView, no script — a bounded, hand-rolled scan of tags. Scripts,
 * styles and comments are cut first; every value has its tags stripped, entities minimally decoded (named
 * `amp lt gt quot apos nbsp` and numeric), control and Bidi-format characters removed, whitespace collapsed, and is
 * capped at [LinkPreview.MAX_TITLE_CHARS] / [LinkPreview.MAX_DESCRIPTION_CHARS]. Whatever a hostile page puts in a
 * value comes out as plain characters a Compose Text draws and nothing ever evaluates.
 *
 * Pure JVM. Every pattern is bounded (tag lengths, raw value lengths, block ends found by indexOf), so a page built
 * to make a regex backtrack costs at most linear time in the capped input.
 */
object HtmlMeta {
    /** The metadata of [html]; fields the page does not carry (or that clean to nothing) are null. */
    fun scan(html: String): PageMeta {
        val text = withoutInertBlocks(html)
        val metas = metaTags(text)

        fun meta(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
            metas.firstOrNull { tag ->
                (tag["property"] ?: tag["name"])?.equals(key, ignoreCase = true) == true && tag["content"] != null
            }?.get("content")
        }

        val pageTitle = titleText(text)
        val title =
            clean(meta("og:title"), LinkPreview.MAX_TITLE_CHARS) ?: clean(pageTitle, LinkPreview.MAX_TITLE_CHARS)
        val description = clean(meta("og:description", "description"), LinkPreview.MAX_DESCRIPTION_CHARS)
        val image =
            meta("og:image:secure_url", "og:image", "og:image:url")
                ?.let { decodeEntities(it).trim() }
                ?.takeIf { it.isNotEmpty() && it.length <= LinkPreview.MAX_URL_CHARS }
        return PageMeta(title, description, image)
    }

    /**
     * [raw] as inert, single-line plain text of at most [maxChars] chars, or null when nothing is left: tags stripped
     * (before and after entity decoding, so an encoded `&lt;script&gt;` cannot come back as a tag), control and Bidi
     * characters dropped, whitespace collapsed, cut on a character boundary.
     */
    fun clean(
        raw: String?,
        maxChars: Int,
    ): String? {
        if (raw == null) return null
        val decoded = decodeEntities(TAG.replace(raw.take(MAX_RAW_CHARS), " "))
        val text =
            TAG.replace(decoded, " ")
                .filterNot { it in BIDI_CONTROLS || (it.isISOControl() && !it.isWhitespace()) }
                .replace(WHITESPACE, " ")
                .trim()
        return truncate(text, maxChars).takeIf { it.isNotEmpty() }
    }

    /** The minimal entity set: the five XML entities, `&nbsp;`, and numeric `&#NN;` / `&#xHH;` (valid code points). */
    fun decodeEntities(text: String): String = ENTITY.replace(text) { match ->
        val name = match.groupValues[1]
        when {
            name.startsWith("#x", ignoreCase = true) -> codePoint(name.substring(2).toIntOrNull(HEX))
            name.startsWith("#") -> codePoint(name.substring(1).toIntOrNull())
            else -> NAMED[name.lowercase()]
        } ?: match.value
    }

    /** [html] with every comment, script and style block blanked; an unclosed one runs to the end. Linear. */
    private fun withoutInertBlocks(html: String): String {
        val out = StringBuilder(html.length)
        var index = 0
        while (index < html.length) {
            val open = INERT_OPEN.find(html, index) ?: break
            out.append(html, index, open.range.first).append(' ')
            val closer = INERT_CLOSE.getValue(open.value.lowercase())
            val close = html.indexOf(closer, open.range.last + 1, ignoreCase = true)
            index = if (close < 0) html.length else close + closer.length
        }
        if (index < html.length) out.append(html, index, html.length)
        return out.toString()
    }

    /**
     * The attributes of the first [MAX_META_TAGS] `<meta …>` tags of [html], each at most [MAX_TAG_CHARS] long (a
     * longer one is skipped). Each tag's end is found by indexOf and the scan resumes after it: linear in [html].
     */
    private fun metaTags(html: String): List<Map<String, String>> {
        val tags = mutableListOf<Map<String, String>>()
        var index = 0
        while (index >= 0 && tags.size < MAX_META_TAGS) {
            val start = META_OPEN.find(html, index)?.range?.first ?: -1
            val close = if (start < 0) -1 else html.indexOf('>', start)
            if (close > 0 && close - start <= MAX_TAG_CHARS) tags += attributes(html.substring(start, close))
            index = if (close < 0) -1 else close + 1
        }
        return tags
    }

    /** The raw text between the first `<title …>` and its `</title`, or null. */
    private fun titleText(html: String): String? {
        val open = TITLE_OPEN.find(html) ?: return null
        val close = html.indexOf("</title", open.range.last + 1, ignoreCase = true)
        return if (close < 0) null else html.substring(open.range.last + 1, close)
    }

    /** [text] cut to at most [maxChars] UTF-16 chars, never splitting a surrogate pair. */
    private fun truncate(
        text: String,
        maxChars: Int,
    ): String {
        if (text.length <= maxChars) return text
        val end = if (text[maxChars - 1].isHighSurrogate()) maxChars - 1 else maxChars
        return text.substring(0, end).trimEnd()
    }

    private fun codePoint(value: Int?): String? = value
        ?.takeIf { it in 1..Character.MAX_CODE_POINT && it !in SURROGATES }
        ?.let { String(Character.toChars(it)) }

    /** A tag's attributes, names lowercased; values are cleaned later by [clean]. */
    private fun attributes(tag: String): Map<String, String> = ATTRIBUTE.findAll(tag).associate { match ->
        val groups = match.groups
        val value = groups[VALUE_DOUBLE]?.value ?: groups[VALUE_SINGLE]?.value ?: groups[VALUE_BARE]?.value
        match.groupValues[1].lowercase() to value.orEmpty()
    }

    private const val HEX = 16
    private const val VALUE_DOUBLE = 3
    private const val VALUE_SINGLE = 4
    private const val VALUE_BARE = 5

    /** The most raw characters of one value [clean] looks at: far past any cap, and a bound on the tag scan. */
    private const val MAX_RAW_CHARS = 16_384
    private val SURROGATES = 0xD800..0xDFFF

    private val INERT_OPEN = Regex("<!--|<script|<style", RegexOption.IGNORE_CASE)
    private val INERT_CLOSE = mapOf("<!--" to "-->", "<script" to "</script", "<style" to "</style")
    private val TITLE_OPEN = Regex("<title\\b[^>]{0,256}>", RegexOption.IGNORE_CASE)
    private val META_OPEN = Regex("<meta\\b", RegexOption.IGNORE_CASE)

    /** The most `<meta>` tags read, and the longest one: far past any real head, a bound on the attribute scan. */
    private const val MAX_META_TAGS = 64
    private const val MAX_TAG_CHARS = 1_024
    private val ATTRIBUTE = Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))")
    private val TAG = Regex("<[^<>]{0,4096}>")
    private val ENTITY = Regex("&(#[xX][0-9A-Fa-f]{1,6}|#[0-9]{1,7}|[A-Za-z]{2,6});")
    private val WHITESPACE = Regex("\\s+")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")

    /** Unicode's Bidi_Control characters (as app.msgr.core.conversation.MessageLinks refuses): they reorder drawing. */
    private val BIDI_CONTROLS: Set<Char> =
        (listOf(0x061C, 0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069)).map { Char(it) }.toSet()
}
