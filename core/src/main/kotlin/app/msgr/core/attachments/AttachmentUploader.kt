package app.msgr.core.attachments

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** What the pointer says beyond the file itself: view-once, image dimensions, a voice note's duration. */
data class AttachmentOptions(
    val viewOnce: Boolean = false,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val expireAfterSendSeconds: Int? = null,
)

/** Outcome of [AttachmentUploader.upload]: a value, never an exception, carrying no key and no URL. */
sealed interface AttachmentUploadResult {
    /**
     * The ciphertext is in the object store: [pointer] goes into the message, and [outboxFileName] (a file in the
     * uploader's outbox directory) is deleted once that message is sent.
     */
    data class Uploaded(
        val pointer: AttachmentPointer,
        val outboxFileName: String,
    ) : AttachmentUploadResult

    /** Over 100 MiB (plaintext, or its ciphertext over the server's cap); refused before any request. */
    data object TooLarge : AttachmentUploadResult

    /** The picked file could not be read, or the outbox could not be written. */
    data object SourceUnreadable : AttachmentUploadResult

    /** No HTTP response arrived (offline, DNS, TLS). */
    data object NetworkUnavailable : AttachmentUploadResult

    /** The msgr API or the object store refused with [status]. */
    data class Rejected(
        val status: Int,
    ) : AttachmentUploadResult

    /** A reply outside the wire contract (not JSON, a non-https URL, a content-length that is not ours). */
    data object InvalidResponse : AttachmentUploadResult
}

/**
 * The send half of an attachment (MSGR-5.4-ANDROID), in the ticket's order:
 *
 * 1. refuse anything over 100 MiB BEFORE touching the network — the plaintext over [MAX_PLAINTEXT_BYTES], or its
 *    ciphertext over the server's cap [MAX_CIPHERTEXT_BYTES] (msgr-server ATTACHMENT_MAX_BYTES caps the CIPHERTEXT, so
 *    exactly 100 MiB of plaintext, 104 859 200 bytes encrypted, would be a guaranteed 400);
 * 2. encrypt the source under a fresh key and nonce ([AttachmentCipher]) into [outboxDir]/<uuid>;
 * 3. POST /attachments/upload-url {contentLength = the ciphertext's length} → {attachmentId, uploadUrl, uploadHeaders};
 * 4. PUT the ciphertext to uploadUrl through [blobs] (streamed, Content-Length = its length, no msgr credential).
 *
 * Every failure deletes the outbox file. Blocking: run it off the main thread and OUTSIDE the protocol lock — a
 * 100 MiB PUT must not hold up receiving. Logs event names only, never a key, a URL or a file name.
 */
// detekt ReturnCount: upload is a guard-clause sequence; each early return is one typed result.
@Suppress("ReturnCount")
class AttachmentUploader(
    private val http: HttpTransport,
    private val blobs: BlobTransport,
    private val outboxDir: File,
    private val logger: Logger? = null,
    private val cipher: AttachmentCipher = AttachmentCipher(),
) {
    /** Encrypts and uploads [source]; see the class comment for the order and [AttachmentUploadResult] for outcomes. */
    fun upload(
        source: AttachmentSource,
        options: AttachmentOptions = AttachmentOptions(),
    ): AttachmentUploadResult {
        if (isTooLarge(source.size)) return AttachmentUploadResult.TooLarge
        val key = AttachmentCipher.newKey()
        val nonce = AttachmentCipher.newNonce()
        val name = UUID.randomUUID().toString()
        val file = File(outboxDir, name)
        val encrypted =
            when (val local = encryptTo(source, file, key, nonce)) {
                is Local.Done -> local.encrypted
                is Local.Failed -> {
                    file.delete()
                    return local.result
                }
            }
        val attachmentId =
            when (val remote = sendCiphertext(file, encrypted)) {
                is Remote.Stored -> remote.attachmentId
                is Remote.Failed -> {
                    file.delete()
                    logger?.warn(TAG, "attachment_upload_failed")
                    return remote.failure
                }
            }
        val pointer =
            AttachmentPointer(
                attachmentId = attachmentId,
                key = key,
                nonce = nonce,
                digest = encrypted.digest,
                size = encrypted.plaintextLength,
                contentType = source.contentType,
                fileName = source.fileName,
                durationMs = options.durationMs,
                viewOnce = options.viewOnce,
                width = options.width,
                height = options.height,
                expireAfterSendSeconds = options.expireAfterSendSeconds,
            )
        return AttachmentUploadResult.Uploaded(pointer, name)
    }

    private fun encryptTo(
        source: AttachmentSource,
        file: File,
        key: ByteArray,
        nonce: ByteArray,
    ): Local = try {
        outboxDir.mkdirs()
        val encrypted =
            source.open().use { raw ->
                file.outputStream().use { out -> cipher.encrypt(Bounded(raw), out, key, nonce) }
            }
        // The source's reported size is only a hint (a content provider may not know it): the bytes actually read
        // decide, and they too must fit.
        if (isTooLarge(encrypted.plaintextLength)) {
            Local.Failed(AttachmentUploadResult.TooLarge)
        } else {
            Local.Done(encrypted)
        }
    } catch (_: TooLargeWhileReading) {
        Local.Failed(AttachmentUploadResult.TooLarge)
    } catch (_: IOException) {
        logger?.warn(TAG, "attachment_source_unreadable")
        Local.Failed(AttachmentUploadResult.SourceUnreadable)
    }

    private fun sendCiphertext(
        file: File,
        encrypted: EncryptedAttachment,
    ): Remote {
        val length = encrypted.ciphertextLength
        val slot =
            try {
                val body = AttachmentJsonFormat.encodeToString(UploadUrlRequest(length))
                val response = http.execute(HttpRequest(HttpMethod.POST, UPLOAD_URL_PATH, body, authenticated = true))
                if (response.status !in HTTP_OK) return Remote.Failed(AttachmentUploadResult.Rejected(response.status))
                AttachmentJsonFormat.decodeFromString<UploadUrlResponse>(response.body)
            } catch (_: IOException) {
                return Remote.Failed(AttachmentUploadResult.NetworkUnavailable)
            } catch (_: SerializationException) {
                return Remote.Failed(AttachmentUploadResult.InvalidResponse)
            } catch (_: IllegalArgumentException) {
                return Remote.Failed(AttachmentUploadResult.InvalidResponse)
            }
        if (!slot.fits(length)) return Remote.Failed(AttachmentUploadResult.InvalidResponse)
        val status =
            try {
                blobs.put(slot.uploadUrl, slot.uploadHeaders, length) { file.inputStream() }
            } catch (_: IOException) {
                return Remote.Failed(AttachmentUploadResult.NetworkUnavailable)
            }
        return if (status in HTTP_OK) {
            Remote.Stored(slot.attachmentId)
        } else {
            Remote.Failed(AttachmentUploadResult.Rejected(status))
        }
    }

    /** An https upload URL, an id that is one safe path segment, and (when the server names one) our content-length. */
    private fun UploadUrlResponse.fits(length: Long): Boolean {
        val declared = uploadHeaders.entries.firstOrNull { it.key.equals(CONTENT_LENGTH, ignoreCase = true) }?.value
        val lengthMatches = declared == null || declared == length.toString()
        return uploadUrl.startsWith(HTTPS) && AttachmentPointer.isSafeId(attachmentId) && lengthMatches
    }

    private sealed interface Local {
        class Done(
            val encrypted: EncryptedAttachment,
        ) : Local

        class Failed(
            val result: AttachmentUploadResult,
        ) : Local
    }

    private sealed interface Remote {
        class Stored(
            val attachmentId: String,
        ) : Remote

        class Failed(
            val failure: AttachmentUploadResult,
        ) : Remote
    }

    /** Refuses to read past [MAX_PLAINTEXT_BYTES], so a source that under-reported its size stops early. */
    private class Bounded(
        input: InputStream,
    ) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int = super.read().also { if (it >= 0) counted(1) }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = super.read(b, off, len).also { if (it > 0) counted(it.toLong()) }

        private fun counted(bytes: Long) {
            count += bytes
            if (count > MAX_PLAINTEXT_BYTES) throw TooLargeWhileReading()
        }
    }

    private class TooLargeWhileReading : IOException("attachment over the size limit")

    /** The size limits, and the route this half calls. */
    companion object {
        /** The ticket's limit: 100 MiB of plaintext. */
        const val MAX_PLAINTEXT_BYTES = 104_857_600L

        /** msgr-server's cap on the declared (ciphertext) content-length, ATTACHMENT_MAX_BYTES: also 100 MiB. */
        const val MAX_CIPHERTEXT_BYTES = 104_857_600L

        /**
         * True when [plainSize] bytes may not be sent: over 100 MiB, or encrypting to over the server's cap. A negative
         * size means "unknown" and is not refused here; the bytes actually read are checked while encrypting.
         */
        fun isTooLarge(plainSize: Long): Boolean = plainSize >= 0 &&
            (plainSize > MAX_PLAINTEXT_BYTES || AttachmentCipher.ciphertextLength(plainSize) > MAX_CIPHERTEXT_BYTES)

        internal const val UPLOAD_URL_PATH = "/attachments/upload-url"
        private const val CONTENT_LENGTH = "content-length"
        private const val HTTPS = "https://"
        private const val TAG = "msgr.attachments"
        private val HTTP_OK = 200..299
    }
}
