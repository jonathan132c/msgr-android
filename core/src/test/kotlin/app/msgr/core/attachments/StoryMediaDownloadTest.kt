package app.msgr.core.attachments

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import javax.crypto.Cipher

/** The production pointer path used by StoryMediaRuntime, with an in-memory encrypted-sink stand-in. */
class StoryMediaDownloadTest {
    @TempDir
    lateinit var directory: File

    private val plain = ByteArray(AttachmentCipher.CHUNK_SIZE + 40) { (it % 251).toByte() }
    private val key = AttachmentCipher.newKey()
    private val nonce = AttachmentCipher.newNonce()
    private val encrypted = ByteArrayOutputStream().also {
        AttachmentCipher().encrypt(plain.inputStream(), it, key, nonce)
    }
    private val bytes = encrypted.toByteArray()
    private var cipherCreations = 0
    private var opens = 0
    private var deletes = 0
    private var output: ByteArrayOutputStream? = null
    private var blobStatus = 200
    private var offline = false
    private var lookupStatus = 200
    private val pointer = AttachmentPointer(
        attachmentId = "story-attachment",
        key = key,
        nonce = nonce,
        digest = digest(bytes),
        size = plain.size.toLong(),
        contentType = "image/jpeg",
    )

    private val http = object : HttpTransport {
        override fun execute(request: HttpRequest): HttpResponse = HttpResponse(
            lookupStatus,
            """{"downloadUrl":"https://blob.test/story"}""",
        )
    }
    private val blobs = object : BlobTransport {
        override fun put(url: String, headers: Map<String, String>, contentLength: Long, open: () -> InputStream): Int {
            error("viewing must never upload")
        }

        override fun get(url: String, sink: OutputStream): Int {
            if (offline) throw IOException("offline")
            if (blobStatus == 200) sink.write(bytes)
            return blobStatus
        }
    }

    private fun download(pointer: AttachmentPointer = this.pointer): PointerDownload {
        val cipher = AttachmentCipher {
            cipherCreations++
            Cipher.getInstance("AES/GCM/NoPadding")
        }
        val downloader = AttachmentPointerDownloader(http, blobs, directory, cipher)
        return downloader.download(
            pointer,
            open = {
                opens++
                ByteArrayOutputStream().also { output = it }
            },
            delete = {
                deletes++
                output = null
            },
        )
    }

    @Test
    fun `a mismatched digest creates no decrypt cipher and never opens the sink`() {
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertEquals(PointerDownload.DigestMismatch, download(), "digest boundary")
        assertEquals(0, cipherCreations, "cipher created before integrity verification")
        assertEquals(0, opens, "sink opened for corrupt media")
        assertTrue(directory.listFiles().isNullOrEmpty(), "temporary ciphertext retained")
    }

    @Test
    fun `transport failures never decrypt or open the sink`() {
        lookupStatus = 503
        assertEquals(PointerDownload.Retryable, download(), "lookup 503")
        lookupStatus = 200
        blobStatus = 503
        assertEquals(PointerDownload.Retryable, download(), "blob 503")
        offline = true
        assertEquals(PointerDownload.Retryable, download(), "blob IOException")
        assertEquals(0, cipherCreations, "transport created cipher")
        assertEquals(0, opens, "transport opened sink")
        assertTrue(directory.listFiles().isNullOrEmpty(), "transport temp files retained")
    }

    @Test
    fun `a valid digest with a bad final tag deletes partial decrypted output`() {
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertEquals(PointerDownload.DecryptFailed, download(pointer.copy(digest = digest(bytes))), "tag boundary")
        assertEquals(1, opens, "first complete chunk did not reach encrypted sink")
        assertEquals(1, deletes, "partial encrypted output not deleted")
        assertEquals(null, output, "partial output survived")
        assertTrue(directory.listFiles().isNullOrEmpty(), "temporary ciphertext retained")
    }

    @Test
    fun `successful media uses the same verified pointer path without a chat row`() {
        assertEquals(PointerDownload.Ready, download(), "verified result")
        assertArrayEquals(plain, output?.toByteArray(), "decrypted content")
        assertEquals(1, opens, "sink opened more than once")
        assertTrue(directory.listFiles().isNullOrEmpty(), "download retained a disk file")
    }

    private fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
