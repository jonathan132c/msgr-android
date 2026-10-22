package app.msgr.android.net

import app.msgr.core.previews.AddressPolicy
import app.msgr.core.previews.HostResolver
import app.msgr.core.previews.PreviewResponse
import app.msgr.core.previews.PreviewTransport
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * The link-preview fetch's network leg (MSGR-5.12-ANDROID), used only on the SENDER's device after the user tapped
 * "Generate preview". Its OWN OkHttpClient, deliberately not MsgrHttp's: the linked site must never see msgr's
 * Authorization header, its TLS trust or a cookie. By construction:
 *
 * - no redirect is followed here ([PreviewTransport] contract) — :core's LinkPreviewFetcher follows each one itself,
 *   after re-checking its scheme and addresses;
 * - every DNS answer goes through [GuardedDns]: an address :core's [AddressPolicy] refuses (loopback, private,
 *   link-local, unspecified) fails the lookup, so the connection can only go to an address the policy allowed — the
 *   fetcher's own pre-check names the failure, this is the guard at the socket;
 * - no cookie jar, no cache, no interceptor (nothing reaches a log), cleartext refused app-wide;
 * - each hop gets the fetcher's remaining budget as its call timeout.
 *
 * DNS rebinding: a host whose answer changes between the fetcher's pre-check and the connection is checked again
 * here, at the lookup OkHttp connects with, so the socket only ever goes to an address this guard allowed.
 */
class PreviewHttp internal constructor(
    private val client: OkHttpClient,
) : PreviewTransport {
    /** The production client over the system resolver. */
    constructor() : this(newClient(SystemResolver))

    override fun get(
        url: String,
        timeoutMs: Long,
    ): PreviewResponse {
        if (!url.startsWith(HTTPS, ignoreCase = true)) throw IOException("refusing a non-https preview URL")
        val request =
            try {
                Request
                    .Builder()
                    .url(url)
                    .get()
                    .header(ACCEPT, ACCEPT_TYPES)
                    .build()
            } catch (e: IllegalArgumentException) {
                // A url OkHttp cannot parse is a failed hop like any other, never a crash.
                throw IOException("unparseable preview URL", e)
            }
        val call = client.newCall(request)
        call.timeout().timeout(timeoutMs.coerceAtLeast(1), TimeUnit.MILLISECONDS)
        val response = call.execute()
        val body: InputStream = response.body?.byteStream() ?: ByteArrayInputStream(ByteArray(0))
        return PreviewResponse(
            status = response.code,
            location = response.header(LOCATION),
            contentType = response.header(CONTENT_TYPE),
            contentLength = response.header(CONTENT_LENGTH)?.toLongOrNull(),
            body = ClosingStream(body) { response.close() },
        )
    }

    /** Closes the OkHttp response with its body stream, so an abandoned (capped) read releases the connection. */
    private class ClosingStream(
        private val input: InputStream,
        private val onClose: () -> Unit,
    ) : InputStream() {
        override fun read(): Int = input.read()

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = input.read(b, off, len)

        override fun close() {
            try {
                input.close()
            } finally {
                onClose()
            }
        }
    }

    /** [resolver]'s answer, refused whole when any address is not public ([AddressPolicy]). */
    internal class GuardedDns(
        private val resolver: HostResolver,
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = resolver.resolve(hostname)
            if (addresses.isEmpty() || !addresses.all(AddressPolicy::isPublic)) {
                throw UnknownHostException("preview host resolves to a refused address")
            }
            return addresses
        }
    }

    /** The system resolver, as :core's [HostResolver]; also what LinkPreviewFetcher checks before each hop. */
    object SystemResolver : HostResolver {
        override fun resolve(host: String): List<InetAddress> = Dns.SYSTEM.lookup(host)
    }

    internal companion object {
        private const val HTTPS = "https://"
        private const val ACCEPT = "Accept"
        private const val ACCEPT_TYPES = "text/html,application/xhtml+xml,image/jpeg,image/png,image/webp,image/gif"
        private const val LOCATION = "Location"
        private const val CONTENT_TYPE = "Content-Type"
        private const val CONTENT_LENGTH = "Content-Length"

        /** The preview client over [resolver]: redirects off, no cookies or cache, the guarded resolver. */
        fun newClient(resolver: HostResolver): OkHttpClient = OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .dns(GuardedDns(resolver))
            .build()
    }
}
