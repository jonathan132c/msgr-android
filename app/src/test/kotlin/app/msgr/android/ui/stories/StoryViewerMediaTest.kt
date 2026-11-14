package app.msgr.android.ui.stories

import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentSink
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Random

/**
 * MSGR-23.11-ANDROID AC5 (unit, on the download path): a story photo goes through MSGR-5.4's AttachmentDownloader via
 * [StoryMediaFetcher]. A digest that does not match is refused BEFORE decrypting — the sink (the EncryptedFile in :app)
 * is never opened, so no plaintext is written anywhere, and the temporary ciphertext is deleted — and is reported as a
 * DECRYPT failure; an object the store no longer has (404) is a DOWNLOAD failure with nothing written either. Both read
 * "Couldn't load this story" on screen (StoryMedia.Failed).
 */
class StoryViewerMediaTest {
    @TempDir
    lateinit var dir: File

    private val plaintext = ByteArray(PLAIN_SIZE).also { Random(7).nextBytes(it) }
    private val key = AttachmentCipher.newKey()
    private val nonce = AttachmentCipher.newNonce()
    private val ciphertext = ByteArrayOutputStream()
    private val digest = AttachmentCipher().encrypt(ByteArrayInputStream(plaintext), ciphertext, key, nonce).digest
    private val pointer =
        AttachmentPointer(ATTACHMENT, key, nonce, digest, PLAIN_SIZE.toLong(), "image/jpeg")

    /** The relay's download-url route and the object store, serving [blob] (null = gone, 404). */
    private inner class Relay(
        var blob: ByteArray?,
    ) : HttpTransport,
        BlobTransport {
        val calls = mutableListOf<String>()

        override fun execute(request: HttpRequest): HttpResponse {
            calls += "${request.method} ${request.path}"
            return HttpResponse(OK, """{"downloadUrl":"$BLOB_URL"}""")
        }

        override fun put(
            url: String,
            headers: Map<String, String>,
            contentLength: Long,
            open: () -> InputStream,
        ): Int = error("the viewer never uploads")

        override fun get(
            url: String,
            sink: OutputStream,
        ): Int {
            calls += "GET $url"
            val bytes = blob ?: return NOT_FOUND
            sink.write(bytes)
            return OK
        }
    }

    /** The encrypted story file, in memory: what was opened, what it holds, what was deleted. */
    private class MemorySink : AttachmentSink {
        val opened = mutableListOf<String>()
        val held = HashMap<String, ByteArrayOutputStream>()

        override fun open(
            messageId: String,
            index: Int,
        ): OutputStream {
            opened += messageId
            return ByteArrayOutputStream().also { held[messageId] = it }
        }

        override fun delete(
            messageId: String,
            index: Int,
        ) {
            held.remove(messageId)
        }
    }

    private val sink = MemorySink()
    private val temp: File get() = File(dir, "stories-download")

    private fun fetch(relay: Relay) = StoryMediaFetcher(relay, relay, temp, sink).fetch(AUTHOR, TIMESTAMP, pointer)

    @Test
    fun `a good photo is verified and decrypted into the encrypted sink`() {
        val outcome = fetch(Relay(ciphertext.toByteArray()))

        assertEquals(StoryMediaOutcome.Ready, outcome, "outcome")
        assertEquals(listOf(StoryMediaFetcher.rowId(AUTHOR, TIMESTAMP)), sink.opened, "sink opened for the story")
        assertArrayEquals(plaintext, sink.held.values.single().toByteArray(), "plaintext handed to the sink")
        assertEquals(emptyList<String>(), temp.list()?.toList().orEmpty(), "temporary ciphertext left behind")
    }

    @Test
    fun `a digest mismatch is a decrypt failure and writes no plaintext anywhere`() {
        val tampered = ciphertext.toByteArray().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        val relay = Relay(tampered)

        val outcome = fetch(relay)

        assertEquals(StoryMediaOutcome.DecryptFailed, outcome, "outcome for a flipped ciphertext byte")
        assertEquals(listOf("GET $BLOB_URL"), relay.calls.filter { it.startsWith("GET https") }, "the object arrived")
        assertEquals(emptyList<String>(), sink.opened, "the sink was opened for a refused digest")
        assertEquals(emptyList<String>(), temp.list()?.toList().orEmpty(), "temporary ciphertext left behind")
        assertTrue(noFileHolds(plaintext), "a file under the test dir holds the plaintext")
    }

    @Test
    fun `an object the store no longer has is a download failure with nothing written`() {
        val outcome = fetch(Relay(blob = null))

        assertEquals(StoryMediaOutcome.DownloadFailed, outcome, "outcome for a 404")
        assertEquals(emptyList<String>(), sink.opened, "the sink was opened for a missing object")
        assertTrue(noFileHolds(plaintext), "a file under the test dir holds the plaintext")
    }

    private fun noFileHolds(bytes: ByteArray): Boolean = dir.walkTopDown().filter { it.isFile }.none {
        it.readBytes().contentEquals(bytes)
    }

    private companion object {
        const val PLAIN_SIZE = 40_000
        const val OK = 200
        const val NOT_FOUND = 404
        const val ATTACHMENT = "story-attachment-1"
        const val AUTHOR = "00000000-0000-4000-8000-0000000000a1"
        const val TIMESTAMP = 1_700_000_000_000L
        const val BLOB_URL = "https://objects.example/story-attachment-1"
    }
}
