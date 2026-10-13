package app.msgr.core.attachments

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The object-store leg of an attachment (MSGR-5.4-ANDROID): a PUT to a presigned upload URL and a GET from a
 * presigned download URL. Unlike HttpTransport it takes absolute URLs and NEVER attaches the device credential — the
 * URL's signature is the authorization, and the object store must not see msgr's. :app implements it on MsgrHttp's
 * one OkHttpClient (https only); :core's tests record it next to the msgr API calls.
 */
interface BlobTransport {
    /**
     * PUTs exactly [contentLength] bytes from [open] (streamed, never buffered whole) to [url] with [headers] and no
     * other content headers; returns the HTTP status. Throws [IOException] when no response arrived.
     */
    @Throws(IOException::class)
    fun put(
        url: String,
        headers: Map<String, String>,
        contentLength: Long,
        open: () -> InputStream,
    ): Int

    /**
     * GETs [url], streaming a 2xx body into [sink] (not closed); returns the HTTP status (any other writes nothing).
     * Throws [IOException] when no response arrived, the body broke off, or [sink] refused a write.
     */
    @Throws(IOException::class)
    fun get(
        url: String,
        sink: OutputStream,
    ): Int
}

/**
 * One file to send: its plaintext [size] in bytes (negative when the provider does not know it — the bytes read then
 * decide), MIME [contentType] and optional [fileName]; [open] reads it.
 */
interface AttachmentSource {
    val size: Long
    val contentType: String
    val fileName: String?

    /** A fresh stream over the plaintext; the caller closes it. */
    @Throws(IOException::class)
    fun open(): InputStream
}

/**
 * Where a received attachment's plaintext goes (MSGR-5.4-ANDROID): :app writes it into an
 * androidx.security.crypto.EncryptedFile under filesDir/attachments/<messageId>/<index>, so no plaintext touches disk.
 */
interface AttachmentSink {
    /** A stream that stores attachment [index] of message [messageId]; replaces any earlier copy. */
    @Throws(IOException::class)
    fun open(
        messageId: String,
        index: Int,
    ): OutputStream

    /** Deletes what [open] stored for ([messageId], [index]); a no-op when there is nothing. */
    fun delete(
        messageId: String,
        index: Int,
    )
}
