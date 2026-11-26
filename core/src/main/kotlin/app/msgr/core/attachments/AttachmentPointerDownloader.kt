package app.msgr.core.attachments

import app.msgr.core.content.AttachmentPointer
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

/** Separate transport, integrity and decryption outcomes; each caller owns its presentation/retry policy. */
enum class PointerDownload {
    Ready,
    Retryable,
    Refused,
    DigestMismatch,
    Malformed,
    DecryptFailed,
}

/** Shared chat/story pointer path: bounded ciphertext, digest before cipher creation, encrypted output only. */
class AttachmentPointerDownloader(
    private val http: HttpTransport,
    private val blobs: BlobTransport,
    private val tempDir: File,
    private val cipher: AttachmentCipher = AttachmentCipher(),
) {
    /** Blocking; [open] MUST store encrypted bytes. Partial output and temporary ciphertext are deleted. */
    @Suppress("ReturnCount") // One guard for each refused boundary.
    fun download(
        pointer: AttachmentPointer,
        open: () -> OutputStream,
        delete: () -> Unit,
    ): PointerDownload {
        val located = locate(pointer.attachmentId)
        if (located is Located.Refused) return located.result
        val url = (located as Located.Url).url
        tempDir.mkdirs()
        val temp = File(tempDir, UUID.randomUUID().toString())
        try {
            val cap = AttachmentCipher.ciphertextLength(pointer.size)
            val status = try {
                temp.outputStream().use { blobs.get(url, Capped(it, cap)) }
            } catch (_: OverCap) {
                return PointerDownload.Malformed
            } catch (_: IOException) {
                return PointerDownload.Retryable
            }
            if (status !in HTTP_OK) return refusal(status)
            if (temp.length() != cap) return PointerDownload.Malformed
            return decrypt(pointer, temp, open, delete)
        } finally {
            temp.delete()
        }
    }

    @Suppress("ReturnCount") // Success/integrity result and the two distinct decryption failure boundaries.
    private fun decrypt(
        pointer: AttachmentPointer,
        temp: File,
        open: () -> OutputStream,
        delete: () -> Unit,
    ): PointerDownload {
        val output = OpenOnWrite(open)
        var ready = false
        try {
            val result = output.use {
                cipher.decrypt(temp.length(), { temp.inputStream() }, it, pointer.key, pointer.nonce, pointer.digest)
            }
            val complete = result is AttachmentDecryptResult.Decrypted && result.plaintextLength == pointer.size
            if (complete && !output.wasOpened) open().close()
            ready = complete
            return when {
                ready -> PointerDownload.Ready
                result == AttachmentDecryptResult.DigestMismatch -> PointerDownload.DigestMismatch
                else -> PointerDownload.Malformed
            }
        } catch (_: AEADBadTagException) {
            return PointerDownload.DecryptFailed
        } catch (_: IOException) {
            return PointerDownload.DecryptFailed
        } finally {
            if (!ready && output.wasOpened) delete()
        }
    }

    private fun locate(id: String): Located = try {
        require(AttachmentPointer.isSafeId(id)) { "attachment id is not one path segment" }
        val request = HttpRequest(HttpMethod.GET, "/attachments/$id/download-url", null, authenticated = true)
        val response = http.execute(request)
        if (response.status in HTTP_OK) {
            val url = AttachmentJsonFormat.decodeFromString<DownloadUrlResponse>(response.body).downloadUrl
            if (url.startsWith("https://")) Located.Url(url) else Located.Refused(PointerDownload.Refused)
        } else {
            Located.Refused(refusal(response.status))
        }
    } catch (_: IOException) {
        Located.Refused(PointerDownload.Retryable)
    } catch (_: SerializationException) {
        Located.Refused(PointerDownload.Refused)
    } catch (_: IllegalArgumentException) {
        Located.Refused(PointerDownload.Refused)
    }

    private sealed interface Located {
        class Url(val url: String) : Located

        class Refused(val result: PointerDownload) : Located
    }

    private class Capped(out: OutputStream, private val cap: Long) : FilterOutputStream(out) {
        private var written = 0L

        override fun write(b: Int) {
            grow(1)
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            grow(len.toLong())
            out.write(b, off, len)
        }

        private fun grow(bytes: Long) {
            written += bytes
            if (written > cap) throw OverCap()
        }
    }

    private class OpenOnWrite(private val open: () -> OutputStream) : OutputStream() {
        private var target: OutputStream? = null
        val wasOpened: Boolean get() = target != null

        private fun target(): OutputStream = target ?: open().also { target = it }

        override fun write(b: Int) = target().write(b)

        override fun write(b: ByteArray, off: Int, len: Int) = target().write(b, off, len)

        override fun close() {
            target?.close()
        }

        override fun flush() {
            target?.flush()
        }
    }

    private class OverCap : IOException("attachment larger than its pointer says")

    private companion object {
        val HTTP_OK = 200..299

        /** 4xx answers that retrying cannot fix; 408 (timeout) and 429 (rate limit) are retried. */
        val PERMANENT = (400..499).toSet() - setOf(408, 429)

        fun refusal(status: Int): PointerDownload = if (status in PERMANENT) {
            PointerDownload.Refused
        } else {
            PointerDownload.Retryable
        }
    }
}
