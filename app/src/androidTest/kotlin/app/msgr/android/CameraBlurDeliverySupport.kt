package app.msgr.android

import android.os.SystemClock
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/** MSGR-31.9-ANDROID: the send-and-read steps the blur's two delivery proofs share. */

/** How long a send, and the relay's answer to it, may take (bounded; the effect's own signal ends each wait early). */
internal const val DELIVERY_TIMEOUT_MS = 90_000L
private const val POLL_MS = 50L

/** Waits for [done], polling its own signal, and fails by name when [DELIVERY_TIMEOUT_MS] pass. */
internal fun awaitSignal(
    what: String,
    done: () -> Boolean,
) {
    val deadline = SystemClock.uptimeMillis() + DELIVERY_TIMEOUT_MS
    while (!done()) {
        check(SystemClock.uptimeMillis() < deadline) { "$what: not within $DELIVERY_TIMEOUT_MS ms" }
        SystemClock.sleep(POLL_MS)
    }
}

/**
 * Sends [tagged] with [edits] to this relay's peer through the production send
 * ([app.msgr.android.messaging.AttachmentRuntime.sendCapture]) and returns the plaintext the peer got, after the three
 * named steps of [readDelivered].
 */
internal fun ShareRelay.sendPhoto(
    tagged: ByteArray,
    edits: PhotoEdits,
): ByteArray {
    runBlocking {
        val app = targetContext()
        val chat = ConversationFixture.conversation().copy(peerAci = peer.aci)
        MsgrDb.get(app).conversations.upsert(chat)
        val runtime = checkNotNull(Messaging.get(app)) { "no messaging runtime" }
        val store = CaptureStore(app)
        val id = store.newId()
        store.open(id).use { it.write(tagged) }
        val answered = CompletableDeferred<CaptureSendOutcome>()
        val plan = CaptureSendPlan(false, listOf(chat), emptyList())
        runtime.attachments.sendCapture(id, plan, null, edits, null) { answered.complete(it.outcome) }
        assertEquals("the send's answer", CaptureSendOutcome.Enqueued, withTimeout(DELIVERY_TIMEOUT_MS) { answered.await() })
    }
    return readDelivered()
}

/**
 * The attachment the peer received, read in three separately asserted steps: DOWNLOAD (the blob the pointer names is on
 * the relay), DIGEST (it hashes to the pointer's digest) and DECRYPT (the pointer's key opens it). A download miss and a
 * decrypt failure are never merged. Then the capture directory and the record temps must be empty.
 */
internal fun ShareRelay.readDelivered(): ByteArray {
    awaitSignal("the encrypted attachment message on the relay") { opened().any { it is Content.Attachment } }
    val attachments = opened().filterIsInstance<Content.Attachment>()
    assertEquals("exactly one attachment message reached the relay", 1, attachments.size)
    val pointer = attachments.single().attachments.single()
    // (1) DOWNLOAD
    val blob = blobs[pointer.attachmentId]
    assertTrue("DOWNLOAD: no blob on the relay for pointer ${pointer.attachmentId}", blob != null && blob.isNotEmpty())
    // (2) DIGEST
    val digest = MessageDigest.getInstance("SHA-256").digest(checkNotNull(blob))
    assertTrue("DIGEST: the blob does not hash to the pointer's digest", digest.contentEquals(pointer.digest))
    // (3) DECRYPT
    val plain = decryptPointer(blob, pointer)
    awaitSignal("the capture deleted after the send") { captureFiles().isEmpty() }
    assertEquals("record temps after the send", emptyList<String>(), recordTempDir().list().orEmpty().toList())
    return plain
}

private fun decryptPointer(
    blob: ByteArray,
    pointer: AttachmentPointer,
): ByteArray {
    val out = ByteArrayOutputStream()
    val result = AttachmentCipher().decrypt(blob.size.toLong(), { ByteArrayInputStream(blob) }, out, pointer.key, pointer.nonce, pointer.digest)
    assertTrue("DECRYPT: $result", result is AttachmentDecryptResult.Decrypted)
    return out.toByteArray()
}
