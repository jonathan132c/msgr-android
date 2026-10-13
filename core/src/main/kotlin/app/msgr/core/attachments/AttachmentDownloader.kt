package app.msgr.core.attachments

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.log.Logger
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import javax.crypto.AEADBadTagException

/**
 * The receive half of an attachment (MSGR-5.4-ANDROID). For each Pending attachment of a stored row:
 *
 * 1. GET /attachments/{attachmentId}/download-url → a presigned https URL;
 * 2. GET the object through [blobs] into a temporary ciphertext file under [tempDir], refusing more than the pointer's
 *    size can encrypt to;
 * 3. verify the SHA-256 digest BEFORE decrypting, then decrypt chunk by chunk into [sink] (an EncryptedFile in :app);
 * 4. mark it Ready. A digest mismatch, a tag failure, a malformed or oversized object, or a 4xx refusal marks it Failed
 *    ("Couldn't open attachment") and deletes the download and anything written; a network failure or a 5xx leaves it
 *    Pending, so the next trigger retries.
 *
 * The temporary ciphertext is always deleted. Store writes go through [setState], so :app can run them on msgr.db's
 * single writer. Blocking; run it OUTSIDE the protocol lock. Logs event names only.
 */
// detekt LongParameterList: each collaborator is a distinct seam the tests replace; the last two are defaulted.
@Suppress("LongParameterList")
class AttachmentDownloader(
    private val http: HttpTransport,
    private val blobs: BlobTransport,
    private val tempDir: File,
    private val sink: AttachmentSink,
    private val setState: (messageId: String, index: Int, state: AttachmentState) -> Unit,
    private val logger: Logger? = null,
    private val cipher: AttachmentCipher = AttachmentCipher(),
) {
    /** Downloads every Pending attachment of [row]; returns each one's resulting state, by index. */
    fun download(row: MessageRow): Map<Int, AttachmentState> = row.attachments
        .filter { it.state == AttachmentState.Pending }
        .associate { attachment ->
            val state = fetch(row.id, attachment)
            if (state != AttachmentState.Pending) setState(row.id, attachment.index, state)
            if (state == AttachmentState.Failed) logger?.warn(TAG, "attachment_open_failed")
            attachment.index to state
        }

    // detekt ReturnCount: a guard-clause sequence; each early return is the state one failed step leaves behind.
    @Suppress("ReturnCount")
    private fun fetch(
        messageId: String,
        attachment: StoredAttachment,
    ): AttachmentState {
        val pointer = attachment.pointer
        val url =
            when (val located = locate(pointer.attachmentId)) {
                is Located.Url -> located.url
                is Located.Refused -> return located.state
            }
        tempDir.mkdirs()
        val temp = File(tempDir, UUID.randomUUID().toString())
        try {
            val expected = AttachmentCipher.ciphertextLength(pointer.size)
            val status =
                try {
                    temp.outputStream().use { blobs.get(url, Capped(it, expected)) }
                } catch (_: OverCap) {
                    return AttachmentState.Failed
                } catch (_: IOException) {
                    return AttachmentState.Pending
                }
            if (status !in HTTP_OK) return stateFor(status)
            return open(messageId, attachment, temp, expected)
        } finally {
            temp.delete()
        }
    }

    /** Verifies and decrypts [temp] into the sink; anything short of a full, matching plaintext is Failed. */
    private fun open(
        messageId: String,
        attachment: StoredAttachment,
        temp: File,
        expected: Long,
    ): AttachmentState {
        val pointer = attachment.pointer
        // The sink is opened by the first plaintext write, so a refused digest never even creates the file.
        val out = OpenOnWrite { sink.open(messageId, attachment.index) }
        val result =
            try {
                out.use {
                    val length = temp.length()
                    cipher.decrypt(length, { temp.inputStream() }, it, pointer.key, pointer.nonce, pointer.digest)
                }
            } catch (_: AEADBadTagException) {
                AttachmentDecryptResult.Malformed
            } catch (_: IOException) {
                AttachmentDecryptResult.Malformed
            }
        val opened =
            temp.length() == expected &&
                result is AttachmentDecryptResult.Decrypted &&
                result.plaintextLength == pointer.size
        if (!opened && out.wasOpened) sink.delete(messageId, attachment.index)
        // An empty file writes nothing, but must still exist once it is Ready.
        if (opened && !out.wasOpened) sink.open(messageId, attachment.index).close()
        return if (opened) AttachmentState.Ready else AttachmentState.Failed
    }

    private sealed interface Located {
        class Url(
            val url: String,
        ) : Located

        class Refused(
            val state: AttachmentState,
        ) : Located
    }

    private fun locate(attachmentId: String): Located = try {
        // Defence in depth: AttachmentJson already refuses such an id, but a stored row must never forge a path.
        require(AttachmentPointer.isSafeId(attachmentId)) { "attachment id is not one path segment" }
        val response =
            http.execute(HttpRequest(HttpMethod.GET, downloadUrlPath(attachmentId), null, authenticated = true))
        if (response.status in HTTP_OK) {
            val url = AttachmentJsonFormat.decodeFromString<DownloadUrlResponse>(response.body).downloadUrl
            if (url.startsWith(HTTPS)) Located.Url(url) else Located.Refused(AttachmentState.Failed)
        } else {
            Located.Refused(stateFor(response.status))
        }
    } catch (_: IOException) {
        Located.Refused(AttachmentState.Pending)
    } catch (_: SerializationException) {
        Located.Refused(AttachmentState.Failed)
    } catch (_: IllegalArgumentException) {
        Located.Refused(AttachmentState.Failed)
    }

    /** A refusal that will not change (gone, forbidden) fails the attachment; a busy or broken server is retried. */
    private fun stateFor(status: Int): AttachmentState {
        val permanent = status in PERMANENT
        return if (permanent) AttachmentState.Failed else AttachmentState.Pending
    }

    /** Refuses the write that would take the download past [cap] bytes. */
    private class Capped(
        out: OutputStream,
        private val cap: Long,
    ) : FilterOutputStream(out) {
        private var written = 0L

        override fun write(b: Int) {
            grow(1)
            out.write(b)
        }

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            grow(len.toLong())
            out.write(b, off, len)
        }

        private fun grow(bytes: Long) {
            written += bytes
            if (written > cap) throw OverCap()
        }
    }

    /** An OutputStream that opens [open] on its first write; closing an unopened one does nothing. */
    private class OpenOnWrite(
        private val open: () -> OutputStream,
    ) : OutputStream() {
        private var target: OutputStream? = null

        val wasOpened: Boolean get() = target != null

        private fun target(): OutputStream = target ?: open().also { target = it }

        override fun write(b: Int) = target().write(b)

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) = target().write(b, off, len)

        override fun flush() {
            target?.flush()
        }

        override fun close() {
            target?.close()
        }
    }

    private class OverCap : IOException("attachment larger than its pointer says")

    private companion object {
        fun downloadUrlPath(attachmentId: String): String = "/attachments/$attachmentId/download-url"

        const val TAG = "msgr.attachments"
        const val HTTPS = "https://"
        val HTTP_OK = 200..299

        /** 4xx answers that retrying cannot fix; 408 (timeout) and 429 (rate limit) are retried. */
        val PERMANENT = (400..499).toSet() - setOf(408, 429)
    }
}
