package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Color
import app.msgr.core.previews.HostResolver
import app.msgr.core.previews.PreviewResponse
import app.msgr.core.previews.PreviewTransport
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.rules.ExternalResource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The "linked site" of the link-preview route tests (MSGR-5.12-ANDROID, shared since MSGR-11.44-ANDROID): a local TLS
 * server recording every request, serving one page with og metadata (its og:image on the same site) and the JPEG
 * thumbnail. Only the sender's Generate may reach it.
 */
class LinkPreviewSite : ExternalResource() {
    private val server = MockWebServer()
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()

    /** Every request the site received ("METHOD path"). */
    val requests = CopyOnWriteArrayList<String>()

    fun url(path: String): String = server.url(path).toString()

    /**
     * The preview fetch's one hop, over a client that trusts only this site's certificate and follows no
     * redirect — the production fetcher's policy (https, address, redirect count, size, deadline) still decides.
     */
    fun transport(): PreviewTransport {
        val tls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client =
            OkHttpClient
                .Builder()
                .sslSocketFactory(tls.sslSocketFactory(), tls.trustManager)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        return PreviewTransport { url, _ ->
            client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                PreviewResponse(
                    status = response.code,
                    location = response.header("Location"),
                    contentType = response.header("Content-Type"),
                    contentLength = response.header("Content-Length")?.toLongOrNull(),
                    body = ByteArrayInputStream(response.body?.bytes() ?: ByteArray(0)),
                )
            }
        }
    }

    override fun before() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
        val thumbnail = thumbnailJpeg()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += "${request.method} ${request.path}"
                    return if (request.path == THUMB_PATH) {
                        MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(thumbnail))
                    } else {
                        MockResponse()
                            .setHeader("Content-Type", "text/html; charset=utf-8")
                            .setBody(page(url(THUMB_PATH)))
                    }
                }
            }
        server.start()
    }

    override fun after() = server.shutdown()

    private fun page(image: String): String {
        val meta =
            """<meta property="og:title" content="$TITLE">""" +
                """<meta property="og:description" content="$DESCRIPTION">""" +
                """<meta property="og:image" content="$image">"""
        return "<html><head><title>ignored</title>$meta</head><body>agenda</body></html>"
    }

    private fun thumbnailJpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(THUMB_WIDTH, THUMB_HEIGHT, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(THUMB_RED, THUMB_GREEN, THUMB_BLUE))
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    /** What the site serves. */
    companion object {
        const val TITLE = "Tenants meeting agenda"
        const val DESCRIPTION = "Items for Thursday"
        const val THUMB_PATH = "/thumb.jpg"
        private const val THUMB_WIDTH = 64
        private const val THUMB_HEIGHT = 48
        private const val THUMB_RED = 30
        private const val THUMB_GREEN = 120
        private const val THUMB_BLUE = 200
        private const val JPEG_QUALITY = 90
    }
}

/**
 * The fetcher's resolver seam: the local site's host answered with a PUBLIC address, so AddressPolicy lets the
 * hop through (the transport above connects to the local server itself).
 */
object PublicPreviewResolver : HostResolver {
    override fun resolve(host: String): List<InetAddress> {
        val publicAddress = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
        return listOf(InetAddress.getByAddress(host, publicAddress))
    }
}
