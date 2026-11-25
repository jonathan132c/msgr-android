package app.msgr.core.previews

import app.msgr.core.content.LinkPreview
import app.msgr.core.conversation.LinkPreviews
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.Charset
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.UnsupportedCharsetException
import java.util.Locale

/**
 * Generates a link preview on the SENDER's device (MSGR-5.12-ANDROID), only for a draft's link while Link previews
 * is on (generated after a pause in typing since MSGR-5.19-ANDROID). Every decision is here, on the JVM, so each
 * bound is a unit test over [PreviewTransport], [HostResolver] and [clock] fakes:
 *
 * - https only — the url and every redirect target; anything else is [PreviewFailure.NotHttps];
 * - at most [MAX_REDIRECTS] redirects, each followed by THIS code (the transport follows none), and EVERY hop is
 *   re-validated before it is requested: https, a host, and every resolved address public ([AddressPolicy]) — a
 *   loopback, private, link-local or unspecified address is [PreviewFailure.ForbiddenAddress] with no request made;
 * - one [DEADLINE_MS] budget for the whole generate (page and thumbnail), checked between hops and between reads;
 * - at most [MAX_HTML_BYTES] of HTML and [MAX_IMAGE_BYTES] of thumbnail, read no further than the cap plus one byte,
 *   then abandoned: [PreviewFailure.TooLarge];
 * - the HTML is read as inert text by [HtmlMeta]; nothing is rendered or evaluated.
 *
 * A thumbnail that cannot be fetched never fails the preview: it is generated without an image, and
 * [Result.Fetched.imageFailure] says why. Logs nothing (the url is message content).
 */
// detekt ReturnCount: each hop and read check is a guard clause ending in its own typed failure.
@Suppress("ReturnCount")
class LinkPreviewFetcher(
    private val transport: PreviewTransport,
    private val resolver: HostResolver,
    private val clock: () -> Long,
) {
    /** What one generate produced. */
    sealed interface Result {
        /** The page's metadata, its fetched [image] (raw bytes, before re-encoding) or why there is none. */
        class Fetched(
            val url: String,
            val meta: PageMeta,
            val image: ByteArray?,
            val imageFailure: PreviewFailure?,
        ) : Result {
            override fun toString(): String = "Fetched(meta=$meta, image=${image?.size}, imageFailure=$imageFailure)"
        }

        /** No preview: [failure] says why. The draft is still sent, text only. */
        data class Failed(
            val failure: PreviewFailure,
        ) : Result
    }

    /** Fetches [url]'s page and, when it names one, its https thumbnail, within one [DEADLINE_MS] budget. */
    fun generate(url: String): Result {
        val deadline = clock() + DEADLINE_MS
        val page =
            when (val read = fetch(url, deadline, MAX_HTML_BYTES) { isHtml(it) }) {
                is Read.Failed -> return Result.Failed(read.failure)
                is Read.Bytes -> read
            }
        val meta = HtmlMeta.scan(decode(page.bytes, page.contentType))
        if (meta.title == null && meta.description == null) return Result.Failed(PreviewFailure.BadMetadata)
        val imageUrl = meta.imageUrl?.let { resolve(page.finalUrl, it) }
        if (imageUrl == null) return Result.Fetched(url, meta, null, null)
        return when (val image = fetch(imageUrl, deadline, MAX_IMAGE_BYTES) { isRasterImage(it) }) {
            is Read.Bytes -> Result.Fetched(url, meta, image.bytes, null)
            is Read.Failed -> Result.Fetched(url, meta, null, image.failure)
        }
    }

    /** The body of [url] after its redirects, capped at [cap] bytes, if its content type passes [accepts]. */
    private fun fetch(
        url: String,
        deadline: Long,
        cap: Long,
        accepts: (String?) -> Boolean,
    ): Read {
        var current = url
        var redirects = 0
        while (true) {
            vet(current, deadline)?.let { return Read.Failed(it) }
            val response =
                try {
                    transport.get(current, deadline - clock())
                } catch (_: InterruptedIOException) {
                    return Read.Failed(PreviewFailure.Timeout)
                } catch (_: IOException) {
                    return Read.Failed(PreviewFailure.Network)
                }
            response.use {
                if (it.status !in REDIRECT_STATUSES) return body(it, current, deadline, cap, accepts)
                if (redirects == MAX_REDIRECTS) return Read.Failed(PreviewFailure.RedirectLimit)
                val location = it.location ?: return Read.Failed(PreviewFailure.BadMetadata)
                val target = resolve(current, location) ?: return Read.Failed(PreviewFailure.NotHttps)
                redirects++
                current = target
            }
        }
    }

    /** Null when [url] may be requested now; else why not. Runs before EVERY hop, so a redirect cannot skip it. */
    private fun vet(
        url: String,
        deadline: Long,
    ): PreviewFailure? {
        if (!LinkPreview.isHttps(url) || url.length > LinkPreview.MAX_URL_CHARS) return PreviewFailure.NotHttps
        if (clock() >= deadline) return PreviewFailure.Timeout
        val host = hostOf(url) ?: return PreviewFailure.NotHttps
        val addresses =
            try {
                resolver.resolve(host)
            } catch (_: InterruptedIOException) {
                return PreviewFailure.Timeout
            } catch (_: IOException) {
                return PreviewFailure.Network
            }
        if (addresses.isEmpty() || !addresses.all(AddressPolicy::isPublic)) return PreviewFailure.ForbiddenAddress
        return if (clock() >= deadline) PreviewFailure.Timeout else null
    }

    // detekt LongParameterList: the response and the four bounds it is read under.
    @Suppress("LongParameterList")
    private fun body(
        response: PreviewResponse,
        url: String,
        deadline: Long,
        cap: Long,
        accepts: (String?) -> Boolean,
    ): Read {
        if (response.status !in OK_STATUSES || !accepts(response.contentType)) {
            return Read.Failed(PreviewFailure.BadMetadata)
        }
        if ((response.contentLength ?: 0L) > cap) return Read.Failed(PreviewFailure.TooLarge)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER)
        try {
            while (true) {
                // Never ask for more than one byte past the cap: that byte is how an over-long body is detected.
                val want = minOf(buffer.size.toLong(), cap + 1 - out.size()).toInt()
                val read = response.body.read(buffer, 0, want)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > cap) return Read.Failed(PreviewFailure.TooLarge)
                if (clock() >= deadline) return Read.Failed(PreviewFailure.Timeout)
            }
        } catch (_: InterruptedIOException) {
            return Read.Failed(PreviewFailure.Timeout)
        } catch (_: IOException) {
            return Read.Failed(PreviewFailure.Network)
        }
        return Read.Bytes(out.toByteArray(), response.contentType, url)
    }

    private sealed interface Read {
        class Bytes(
            val bytes: ByteArray,
            val contentType: String?,
            val finalUrl: String,
        ) : Read

        class Failed(
            val failure: PreviewFailure,
        ) : Read
    }

    /** The limits, each pinned by LinkPreviewFetcherTest on both sides of its boundary. */
    companion object {
        /** The whole generate — page, redirects and thumbnail — in milliseconds. */
        const val DEADLINE_MS = 10_000L

        /** Redirects followed; the next one is [PreviewFailure.RedirectLimit]. */
        const val MAX_REDIRECTS = 3

        /** The most HTML read: 1 MiB. */
        const val MAX_HTML_BYTES = 1L * 1024 * 1024

        /** The most thumbnail read: 5 MiB, the same bound the wire puts on a preview image. */
        const val MAX_IMAGE_BYTES = LinkPreview.MAX_IMAGE_BYTES

        private const val READ_BUFFER = 8 * 1024
        private val OK_STATUSES = 200..299
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private val HTML_TYPES = listOf("text/html", "application/xhtml+xml")
        private val RASTER_TYPES = listOf("image/jpeg", "image/png", "image/webp", "image/gif")

        private fun mediaType(contentType: String?): String? {
            val type = contentType?.substringBefore(';') ?: return null
            return type.trim().lowercase(Locale.ROOT)
        }

        private fun isHtml(contentType: String?): Boolean = mediaType(contentType) in HTML_TYPES

        private fun isRasterImage(contentType: String?): Boolean = mediaType(contentType) in RASTER_TYPES

        /** [bytes] as text in the response's charset, UTF-8 when it names none or one this JVM lacks. */
        private fun decode(
            bytes: ByteArray,
            contentType: String?,
        ): String {
            val name = contentType?.split(';')?.map { it.trim() }
                ?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
                ?.substringAfter('=')?.trim('"', '\'', ' ')
            val charset =
                try {
                    name?.let { Charset.forName(it) } ?: Charsets.UTF_8
                } catch (_: IllegalCharsetNameException) {
                    Charsets.UTF_8
                } catch (_: UnsupportedCharsetException) {
                    Charsets.UTF_8
                }
            return String(bytes, charset)
        }

        /** [reference] against [base], or null when it does not parse or is not https. */
        internal fun resolve(
            base: String,
            reference: String,
        ): String? = try {
            URI(base).resolve(reference.trim()).toString().takeIf(LinkPreview::isHttps)
        } catch (_: URISyntaxException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        /** The ASCII host [url] connects to (IDN-encoded, IPv6 unbracketed); null with none or with userinfo. */
        internal fun hostOf(url: String): String? {
            val parsed =
                try {
                    URI(url)
                } catch (_: URISyntaxException) {
                    null
                }
            if (parsed?.rawUserInfo != null) return null
            val host = (parsed?.host ?: LinkPreviews.hostOf(url))?.removePrefix("[")?.removeSuffix("]")
            return when {
                host.isNullOrEmpty() -> null
                ':' in host -> host
                else -> toAscii(host)
            }
        }

        private fun toAscii(host: String): String? = try {
            IDN.toASCII(host).takeIf { it.isNotEmpty() }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
