package app.msgr.android.net

import app.msgr.core.attachments.BlobTransport
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The object-store leg of attachments (MSGR-5.4-ANDROID) on MsgrHttp's ONE OkHttpClient: a PUT of the ciphertext to a
 * presigned upload URL and a GET from a presigned download URL. Security, by construction:
 *
 * - https only — any other scheme is refused before a socket opens (cleartext is blocked app-wide anyway);
 * - NO Authorization header — the URL's signature is the credential, and the object store must never see msgr's;
 * - the PUT body streams from the file with Content-Length = its length and NO Content-Type (a header the server did
 *   not sign would break the presigned signature), plus exactly the headers the server returned;
 * - no interceptor (the client has none), so no URL or body reaches a log.
 */
class MsgrBlobs internal constructor(
    private val client: () -> OkHttpClient,
) : BlobTransport {
    /** On MsgrHttp's current client. */
    constructor() : this(MsgrHttp::client)

    override fun put(
        url: String,
        headers: Map<String, String>,
        contentLength: Long,
        open: () -> InputStream,
    ): Int {
        requireHttps(url)
        val body =
            object : RequestBody() {
                override fun contentType(): MediaType? = null

                override fun contentLength(): Long = contentLength

                override fun writeTo(sink: BufferedSink) {
                    open().source().use { sink.writeAll(it) }
                }
            }
        val builder = Request.Builder().url(url).put(body)
        // OkHttp sets Content-Length from the body itself; every other header the server named is sent as given.
        headers.filterKeys { !it.equals(CONTENT_LENGTH, ignoreCase = true) }.forEach { (name, value) ->
            builder.header(name, value)
        }
        client().newCall(builder.build()).execute().use { return it.code }
    }

    override fun get(
        url: String,
        sink: OutputStream,
    ): Int {
        requireHttps(url)
        client().newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            if (response.isSuccessful) {
                val body = response.body ?: throw IOException("empty object-store response")
                body.byteStream().use { it.copyTo(sink) }
            }
            return response.code
        }
    }

    private fun requireHttps(url: String) {
        if (!url.startsWith(HTTPS)) throw IOException("refusing a non-https object-store URL")
    }

    private companion object {
        const val HTTPS = "https://"
        const val CONTENT_LENGTH = "content-length"
    }
}
