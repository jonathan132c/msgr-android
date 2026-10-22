package app.msgr.core.previews

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * ONE HTTP hop of a link-preview fetch (MSGR-5.12-ANDROID): a GET of an https url that does NOT follow redirects and
 * sends no credential, cookie or Authorization header. [LinkPreviewFetcher] owns every policy decision — scheme,
 * address, redirect count, deadline, size — and calls this only for a hop it has already vetted. :app implements it
 * over a dedicated OkHttpClient (net/PreviewHttp); tests use a recording fake, so the policy is proven on the JVM.
 */
fun interface PreviewTransport {
    /**
     * Opens [url] with at most [timeoutMs] left for the whole hop. Throws [java.io.InterruptedIOException] (incl.
     * SocketTimeoutException) when the hop timed out and [IOException] for any other network failure; a response of
     * any status is returned, never thrown. The caller closes the response.
     */
    @Throws(IOException::class)
    fun get(
        url: String,
        timeoutMs: Long,
    ): PreviewResponse
}

/**
 * One response: its [status], the redirect [location] header (null when absent), its [contentType] and
 * [contentLength] headers (null when absent or unparseable), and the [body] stream, read only as far as the caller's
 * cap and then abandoned.
 */
class PreviewResponse(
    val status: Int,
    val location: String?,
    val contentType: String?,
    val contentLength: Long?,
    val body: InputStream,
) : Closeable {
    override fun close() = body.close()
}

/**
 * Resolves a host to every address it names (MSGR-5.12-ANDROID); the fetcher refuses a hop when ANY of them is not a
 * public unicast address ([AddressPolicy]). :app's PreviewHttp uses the same seam inside OkHttp's Dns, so the address
 * vetted here is the address connected to (see docs/content-schema.md for the remaining rebinding window).
 */
fun interface HostResolver {
    /** Every address of [host]; throws [java.net.UnknownHostException] when it has none. */
    @Throws(IOException::class)
    fun resolve(host: String): List<InetAddress>
}

/**
 * The one rule for which addresses a preview fetch may connect to: public unicast only. Refused — loopback
 * (127/8, ::1), unspecified (0.0.0.0/8, ::), private (10/8, 172.16/12, 192.168/16, fc00::/7, the deprecated
 * fec0::/10), link-local (169.254/16, fe80::/10), carrier-grade NAT shared space (100.64/10), multicast and the
 * IPv4-mapped / IPv4-compatible forms of any refused IPv4 address.
 */
object AddressPolicy {
    /** True when a preview fetch may connect to [address]. */
    fun isPublic(address: InetAddress): Boolean = if (address is Inet4Address) {
        isPublicV4(address.address)
    } else {
        address is Inet6Address && isPublicV6(address.address)
    }

    private fun isPublicV4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and BYTE
        val b = bytes[1].toInt() and BYTE
        val refused =
            a == 0 ||
                a == V4_PRIVATE_A ||
                a == V4_LOOPBACK ||
                (a == V4_LINK_LOCAL_A && b == V4_LINK_LOCAL_B) ||
                (a == V4_PRIVATE_B_A && b in V4_PRIVATE_B_RANGE) ||
                (a == V4_PRIVATE_C_A && b == V4_PRIVATE_C_B) ||
                (a == V4_CGNAT_A && b in V4_CGNAT_RANGE) ||
                a >= V4_MULTICAST_START
        return !refused
    }

    // detekt ReturnCount: the embedded-IPv4 forms are checked first, then the IPv6 ranges.
    @Suppress("ReturnCount")
    private fun isPublicV6(bytes: ByteArray): Boolean {
        val first10Zero = (0 until V6_MAPPED_PREFIX).all { bytes[it].toInt() == 0 }
        if (first10Zero) {
            val eleventh = bytes[V6_MAPPED_PREFIX].toInt() and BYTE
            val twelfth = bytes[V6_MAPPED_PREFIX + 1].toInt() and BYTE
            val mapped = eleventh == BYTE && twelfth == BYTE
            val compatible = eleventh == 0 && twelfth == 0
            // ::ffff:a.b.c.d and ::a.b.c.d (incl. :: and ::1) are judged as the IPv4 address they carry.
            if (mapped || compatible) return isPublicV4(bytes.copyOfRange(V6_V4_OFFSET, V6_BYTES))
        }
        val first = bytes[0].toInt() and BYTE
        val second = bytes[1].toInt() and BYTE
        val refused =
            (first and V6_ULA_MASK) == V6_ULA ||
                (first == V6_LINK_LOCAL_FIRST && (second and V6_LINK_LOCAL_MASK) == V6_LINK_LOCAL_SECOND) ||
                (first == V6_LINK_LOCAL_FIRST && (second and V6_LINK_LOCAL_MASK) == V6_SITE_LOCAL_SECOND) ||
                first == V6_MULTICAST
        return !refused
    }

    private const val BYTE = 0xff
    private const val V4_PRIVATE_A = 10
    private const val V4_LOOPBACK = 127
    private const val V4_LINK_LOCAL_A = 169
    private const val V4_LINK_LOCAL_B = 254
    private const val V4_PRIVATE_B_A = 172
    private val V4_PRIVATE_B_RANGE = 16..31
    private const val V4_PRIVATE_C_A = 192
    private const val V4_PRIVATE_C_B = 168
    private const val V4_CGNAT_A = 100
    private val V4_CGNAT_RANGE = 64..127
    private const val V4_MULTICAST_START = 224
    private const val V6_MAPPED_PREFIX = 10
    private const val V6_V4_OFFSET = 12
    private const val V6_BYTES = 16
    private const val V6_ULA_MASK = 0xfe
    private const val V6_ULA = 0xfc
    private const val V6_LINK_LOCAL_FIRST = 0xfe
    private const val V6_LINK_LOCAL_MASK = 0xc0
    private const val V6_LINK_LOCAL_SECOND = 0x80
    private const val V6_SITE_LOCAL_SECOND = 0xc0
    private const val V6_MULTICAST = 0xff
}

/** Why a preview could not be generated; each is a distinct outcome a test can name (never one generic "failed"). */
enum class PreviewFailure {
    /** The url (or a redirect's target) is not https. */
    NotHttps,

    /** The url (or a redirect's target) resolves to a loopback, private, link-local or otherwise non-public address. */
    ForbiddenAddress,

    /** More than [LinkPreviewFetcher.MAX_REDIRECTS] redirects. */
    RedirectLimit,

    /** The whole generate ran past [LinkPreviewFetcher.DEADLINE_MS]. */
    Timeout,

    /** The page exceeded [LinkPreviewFetcher.MAX_HTML_BYTES] or the image [LinkPreviewFetcher.MAX_IMAGE_BYTES]. */
    TooLarge,

    /** Not an HTML page (or not a raster image), a non-2xx status, or a page with no title or description. */
    BadMetadata,

    /** DNS, connect, TLS or read failure other than a timeout. */
    Network,
}
