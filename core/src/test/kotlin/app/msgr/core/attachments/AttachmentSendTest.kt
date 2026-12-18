package app.msgr.core.attachments

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.registration.HttpMethod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.Random

/**
 * MSGR-5.4-ANDROID AC2: the send path over a recording fake transport — POST /attachments/upload-url, one PUT of the
 * ciphertext to the returned URL, then PUT /messages/{aci} whose decrypted content is the `attachment` kind with the
 * field names docs/content-schema.md's vector uses — and the 100 MiB refusal that makes no request at all.
 */
class AttachmentSendTest {
    @TempDir
    lateinit var outboxDir: File

    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val alice = Party(ALICE, relay, clock)
    private val bob = Party(BOB, relay, clock)

    private class Source(
        override val size: Long,
        override val contentType: String,
        private val bytes: () -> ByteArray,
    ) : AttachmentSource {
        var opened = 0
        override val fileName: String? = null

        override fun open(): InputStream {
            opened++
            return ByteArrayInputStream(bytes())
        }
    }

    private fun schemaVector(name: String): JsonObject {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val fence = Regex("```json [^\\n]*vector=$name[^\\n]*\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
        val json = checkNotNull(fence.find(File(path).readText())) { "no $name vector in $path" }.groupValues[1]
        return Json.parseToJsonElement(json) as JsonObject
    }

    private fun JsonObject.firstPointer(): JsonObject = (this["attachments"] as JsonArray).first() as JsonObject

    @Test
    fun `a 1 MiB photo is uploaded, PUT whole to the returned URL, then sent as an attachment document`() {
        val plaintext = ByteArray(ONE_MIB).also { Random(7).nextBytes(it) }
        val source = Source(ONE_MIB.toLong(), "image/jpeg") { plaintext }
        val deleted = mutableListOf<String>()
        val outbox = Outbox(alice.messages, alice.sender, ALICE, clock, alice.screenshots) { name -> deleted += name }
        val conversation = alice.messages.directConversation(BOB, now)
        val uploader = AttachmentUploader(alice.http, alice.blobs, outboxDir)

        val uploaded = uploader.upload(source, AttachmentOptions(width = 1600, height = 1200))

        check(uploaded is AttachmentUploadResult.Uploaded) { "upload result $uploaded" }
        assertTrue(File(outboxDir, uploaded.outboxFileName).isFile, "no encrypted outbox file before the send")
        val row =
            outbox.enqueueAttachment(
                conversation.id,
                MessageKind.Attachment,
                listOf(StoredAttachment(0, uploaded.pointer, AttachmentState.Ready, uploaded.outboxFileName)),
            )
        now += Outbox.ATTEMPT_AT_MS.first()
        outbox.runDue(now)

        val cipherLength = AttachmentCipher.ciphertextLength(ONE_MIB.toLong())
        assertEquals(1_048_592L, cipherLength, "ciphertext length of 1 MiB")
        val sends = relay.calls.filter { it.callerAci == ALICE && !it.path.startsWith("/keys") }
        assertEquals(
            listOf(
                "POST /attachments/upload-url",
                "PUT ${FakeRelay.BLOB_BASE}${uploaded.pointer.attachmentId}",
                "PUT /messages/$BOB",
            ),
            sends.map { "${it.method} ${it.path}" },
            "alice's calls in order",
        )
        assertEquals("""{"contentLength":$cipherLength}""", sends[0].request.jsonBody, "upload-url body")
        assertTrue(sends[0].request.authenticated, "upload-url must carry the device credential")
        assertEquals(cipherLength, sends[1].bodyLength, "PUT body length")
        assertFalse(sends[1].request.authenticated, "the object-store PUT must not carry the msgr credential")
        assertEquals(cipherLength.toString(), sends[1].headers["content-length"], "PUT carries the minted headers")
        assertEquals(1, relay.calls.count { it.path.startsWith(FakeRelay.BLOB_BASE) }, "object-store calls")

        val envelope = relay.pending(BOB, 1).single()
        val decrypted =
            SessionCipher(bob.protocol, SignalProtocolAddress(ALICE, 1))
                .decrypt(PreKeySignalMessage(Base64.getDecoder().decode(envelope.content)))
        val content = ContentCodec.decode(decrypted)
        check(content is Content.Attachment) { "bob decrypted $content" }
        val document = Json.parseToJsonElement(String(ContentCodec.unpad(decrypted))) as JsonObject
        assertEquals(JsonPrimitive("attachment"), document["kind"], "document kind")
        val sent = content.attachments.single()
        assertEquals(uploaded.pointer, sent, "the pointer bob received")
        assertEquals(ONE_MIB.toLong(), sent.size, "pointer size is the plaintext size")
        val documented = schemaVector("attachment-photo").firstPointer().keys
        assertEquals(documented, document.firstPointer().keys, "pointer field names vs docs/content-schema.md")
        listOf("attachmentId", "key", "nonce", "digest", "size").forEach {
            assertTrue(it in document.firstPointer(), "attachments[0] lacks $it: ${document.firstPointer().keys}")
        }

        assertEquals(MessageStatus.Sent, alice.messages.message(row.id)?.status, "row status after the send")
        assertEquals(listOf(uploaded.outboxFileName), deleted, "outbox files deleted after the send")
        assertStoredObjectOpensTo(plaintext, sent)
    }

    private fun assertStoredObjectOpensTo(
        plaintext: ByteArray,
        pointer: app.msgr.core.content.AttachmentPointer,
    ) {
        val stored = checkNotNull(relay.storedBlobs[pointer.attachmentId]) { "no stored object" }
        val opened = java.io.ByteArrayOutputStream()
        val length = stored.size.toLong()
        val p = pointer
        val result = AttachmentCipher().decrypt(length, { stored.inputStream() }, opened, p.key, p.nonce, p.digest)
        assertEquals(AttachmentDecryptResult.Decrypted(plaintext.size.toLong()), result, "the stored object opens")
        assertTrue(opened.toByteArray().contentEquals(plaintext), "the stored object is the photo")
    }

    /**
     * MSGR-5.14-ANDROID AC1: a GIF goes through the same pipeline as any attachment. Neither its bytes (no GIF87a /
     * GIF89a signature) nor its content type reach the relay or the object store: the object PUT is chunked-AEAD
     * ciphertext with no Content-Type, and image/gif exists only inside the Signal-encrypted content document.
     */
    @Test
    fun `a GIF is uploaded as ciphertext only, with image gif carried inside the encrypted envelope alone`() {
        val plaintext = gif(64 * 1024)
        val source = Source(plaintext.size.toLong(), AttachmentPointer.GIF_CONTENT_TYPE) { plaintext }
        val outbox = Outbox(alice.messages, alice.sender, ALICE, clock, alice.screenshots) {}
        val conversation = alice.messages.directConversation(BOB, now)
        val uploader = AttachmentUploader(alice.http, alice.blobs, outboxDir)

        val uploaded = uploader.upload(source, AttachmentOptions())
        check(uploaded is AttachmentUploadResult.Uploaded) { "upload result $uploaded" }
        val stored = StoredAttachment(0, uploaded.pointer, AttachmentState.Ready, uploaded.outboxFileName)
        outbox.enqueueAttachment(conversation.id, MessageKind.Attachment, listOf(stored))
        now += Outbox.ATTEMPT_AT_MS.first()
        outbox.runDue(now)

        val sends = relay.calls.filter { it.callerAci == ALICE }
        val routes = sends.map { "${it.method} ${it.path}" }
        val blobPut = sends.single { it.path.startsWith(FakeRelay.BLOB_BASE) }
        assertTrue("PUT /messages/$BOB" in routes, "the message was not sent: $routes")
        val blob = checkNotNull(relay.storedBlobs[uploaded.pointer.attachmentId]) { "no stored object" }
        assertEquals(AttachmentCipher.ciphertextLength(plaintext.size.toLong()), blob.size.toLong(), "object length")
        assertFalse(blob.containsBytes(GIF89A) || blob.containsBytes(GIF87A), "the object holds a GIF signature")
        assertFalse(blob.containsBytes(plaintext.copyOfRange(0, 64)), "the object holds the GIF's leading bytes")
        assertFalse(blob.containsBytes(IMAGE_GIF), "the object names image/gif")
        assertTrue(blobPut.headers.keys.none { it.equals("content-type", ignoreCase = true) }, "PUT headers")
        assertEquals(listOf("content-length"), blobPut.headers.keys.toList(), "the PUT carries only minted headers")
        // The plaintext's leading bytes as they would appear base64-encoded in a JSON body.
        val plainBase64 = Base64.getEncoder().encodeToString(plaintext.copyOfRange(0, 48))
        sends.forEach { call ->
            val wire = call.path + call.headers + call.request.jsonBody.orEmpty()
            assertFalse(wire.contains("image/gif", ignoreCase = true), "${call.method} ${call.path} names image/gif")
            assertFalse(wire.contains(plainBase64), "${call.method} ${call.path} carries the GIF's bytes")
        }

        val envelope = relay.pending(BOB, 1).single()
        val decrypted =
            SessionCipher(bob.protocol, SignalProtocolAddress(ALICE, 1))
                .decrypt(PreKeySignalMessage(Base64.getDecoder().decode(envelope.content)))
        val content = ContentCodec.decode(decrypted)
        check(content is Content.Attachment) { "bob decrypted $content" }
        val pointer = content.attachments.single()
        assertEquals(AttachmentPointer.GIF_CONTENT_TYPE, pointer.contentType, "the type inside the envelope")
        assertTrue(pointer.isGif, "bob's pointer is a GIF: $pointer")
        assertStoredObjectOpensTo(plaintext, pointer)
    }

    /** A GIF89a file of [size] bytes: the real signature and logical screen, then deterministic image data. */
    private fun gif(size: Int): ByteArray {
        val head = "GIF89a".toByteArray(Charsets.US_ASCII) + byteArrayOf(4, 0, 3, 0, 0, 0, 0)
        val body = ByteArray(size - head.size).also { Random(14).nextBytes(it) }
        return head + body
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean {
        val starts = 0..size - needle.size
        return starts.any { start -> needle.indices.all { this[start + it] == needle[it] } }
    }

    @Test
    fun `a file of 100 MiB plus one byte makes no request and is TooLarge`() {
        val source = Source(104_857_601L, "application/octet-stream") { error("the stream was read") }
        val uploader = AttachmentUploader(alice.http, alice.blobs, outboxDir)
        val before = relay.calls.size

        val result = uploader.upload(source)

        assertEquals(AttachmentUploadResult.TooLarge, result, "result")
        assertEquals(before, relay.calls.size, "requests made: ${relay.calls.drop(before)}")
        assertEquals(0, source.opened, "the file was opened")
        assertEquals(0, outboxDir.listFiles().orEmpty().size, "outbox files: ${outboxDir.list()?.toList()}")
    }

    @Test
    fun `exactly 100 MiB of plaintext is refused too, because its ciphertext exceeds the server's cap`() {
        assertTrue(AttachmentUploader.isTooLarge(104_857_600L), "100 MiB encrypts to 104 859 200 bytes")
        assertFalse(AttachmentUploader.isTooLarge(104_857_600L - 1_600L), "the largest plaintext that fits")
        assertTrue(AttachmentUploader.isTooLarge(104_857_600L - 1_599L), "one byte more no longer fits")
        assertFalse(AttachmentUploader.isTooLarge(-1L), "an unknown size is checked while reading instead")
    }

    @Test
    fun `a source that under-reports its size is stopped while reading and leaves no outbox file`() {
        val source = Source(-1L, "application/octet-stream") { ByteArray(0) }
        val huge =
            object : AttachmentSource by source {
                override fun open(): InputStream = object : InputStream() {
                    override fun read(): Int = 0

                    override fun read(
                        b: ByteArray,
                        off: Int,
                        len: Int,
                    ): Int = len
                }
            }
        val uploader = AttachmentUploader(alice.http, alice.blobs, outboxDir)

        val result = uploader.upload(huge)

        assertEquals(AttachmentUploadResult.TooLarge, result, "result")
        assertTrue(relay.calls.none { it.path.contains("attachments") }, "an attachment request was made")
        assertEquals(0, outboxDir.listFiles().orEmpty().size, "outbox files left behind")
    }

    @Test
    fun `a refused object-store PUT is Rejected and deletes the outbox file`() {
        relay.blobPutStatus = 403
        val uploader = AttachmentUploader(alice.http, alice.blobs, outboxDir)

        val result = uploader.upload(Source(10, "image/jpeg") { ByteArray(10) })

        assertEquals(AttachmentUploadResult.Rejected(403), result, "result")
        assertEquals(0, outboxDir.listFiles().orEmpty().size, "outbox files left behind")
    }

    @Test
    fun `no response to upload-url is NetworkUnavailable and deletes the outbox file`() {
        val offline =
            object : app.msgr.core.registration.HttpTransport {
                override fun execute(request: app.msgr.core.registration.HttpRequest) = FakeRelay.offline()
            }
        val uploader = AttachmentUploader(offline, alice.blobs, outboxDir)

        val result = uploader.upload(Source(10, "image/jpeg") { ByteArray(10) })

        assertEquals(AttachmentUploadResult.NetworkUnavailable, result, "result")
        assertEquals(0, outboxDir.listFiles().orEmpty().size, "outbox files left behind")
        assertTrue(relay.calls.none { it.method == HttpMethod.PUT && it.path.startsWith("https") }, "a PUT was made")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ONE_MIB = 1_048_576
        const val ALICE = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b1"
        val GIF87A = "GIF87a".toByteArray(Charsets.US_ASCII)
        val GIF89A = "GIF89a".toByteArray(Charsets.US_ASCII)
        val IMAGE_GIF = AttachmentPointer.GIF_CONTENT_TYPE.toByteArray(Charsets.US_ASCII)
    }
}
