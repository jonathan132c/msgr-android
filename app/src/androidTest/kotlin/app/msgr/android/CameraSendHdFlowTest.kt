package app.msgr.android

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.CameraSendFixtures.retrieve
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.log.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-31.7-ANDROID AC3 (and AC1's byte-level mirror): a capture sent with HD on goes through the production
 * AttachmentRuntime.sendCapture over [ShareRelay] at its ORIGINAL resolution and still with none of its metadata.
 * The photo is a 4352x2448 JPEG — larger than MSGR-5.4's 4096 px standard edge, so HD on and off arrive at different
 * sizes — with GPS, device and timestamp EXIF; the clip is a 1920x1080 MP4 with a location box and a creation time.
 * Each is read after the relay: the blob is checked to be uploaded, its digest to match the pointer, THEN decrypted
 * (three separate named failures), then read with ExifInterface / BitmapFactory and MediaMetadataRetriever plus
 * :core's box walker. The recording [Logger] handed to the send is the sink of record for "logs": it must hold none of
 * the caption, the recipient's aci, the conversation's id or title, any 16-byte window of the plaintext, the key or the
 * digest — and a failing send proves the same sink is wired rather than empty. This codebase has no analytics module
 * (only Media3's AnalyticsListener), so logs are the only recorded sink. Waits are on the effect, bounded and named.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendHdFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val sink = RecordingSink()
    private val scratch = File(targetContext().cacheDir, "camera-send-hd").also { it.mkdirs() }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())

    @After
    fun clean() {
        scratch.deleteRecursively()
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }

    @Test
    fun anHdPhotoArrivesAtItsOriginalResolutionWithNoMetadata() {
        val delivered = sendPhoto(hd = true)

        assertEquals("pixel size of the delivered JPEG", PHOTO_W to PHOTO_H, pixelSize(delivered.plaintext))
        assertEquals("pointer size", PHOTO_W to PHOTO_H, delivered.pointer.width to delivered.pointer.height)
        assertNoPhotoMetadata(delivered.plaintext)
        assertSinkHolds(delivered, "an HD photo send")
    }

    @Test
    fun anHdClipArrivesAtItsOriginalResolutionWithNoLocationOrTime() {
        val delivered = sendClip(hd = true)

        val clip = File(scratch, "hd.mp4").also { it.writeBytes(delivered.plaintext) }
        assertEquals("delivered clip width", "1920", retrieve(clip) { extractMetadata(KEY_WIDTH) })
        assertEquals("delivered clip height", "1080", retrieve(clip) { extractMetadata(KEY_HEIGHT) })
        CameraSendMetadataTest.assertCleanAndPlayable(clip)
        assertSinkHolds(delivered, "an HD clip send")
    }

    @Test
    fun withHdOffTheSamePhotoArrivesAtTheStandardSize() {
        val photo = sendPhoto(hd = false)

        assertEquals("standard photo size", STANDARD_PHOTO_W to STANDARD_PHOTO_H, pixelSize(photo.plaintext))
        assertNoPhotoMetadata(photo.plaintext)
    }

    @Test
    fun withHdOffTheSameClipArrivesAtTheStandardSize() {
        val clip = File(scratch, "standard.mp4").also { it.writeBytes(sendClip(hd = false).plaintext) }

        assertEquals("standard clip width", "1280", retrieve(clip) { extractMetadata(KEY_WIDTH) })
        assertEquals("standard clip height", "720", retrieve(clip) { extractMetadata(KEY_HEIGHT) })
        CameraSendMetadataTest.assertCleanAndPlayable(clip)
    }

    @Test
    fun aFailingHdSendReachesTheSameSinkSoItsEmptinessIsNotVacuous() {
        val outcome = sendRaw(hd = true) { store, id -> store.open(id).use { it.write(NOT_AN_IMAGE) } }

        assertEquals("the send of bytes that are not an image", CaptureSendOutcome.Failed, outcome.answer)
        val sawFailure = sink.lines.any { it.startsWith("msgr.attachments/capture_strip_failed") }
        assertTrue("the sink saw no strip failure: ${sink.lines}", sawFailure)
        assertSinkHoldsNothingSecret(emptyList(), outcome.chatId, outcome.chatTitle, "a failing HD send")
        assertTrue("a failed send must keep the capture", captureFiles().isNotEmpty())
    }

    // The pieces of one send, each named so a failure says which boundary broke.

    private class Delivered(
        val pointer: AttachmentPointer,
        val plaintext: ByteArray,
        val chatId: String,
        val chatTitle: String?,
    )

    private class Raw(
        val answer: CaptureSendOutcome,
        val chatId: String,
        val chatTitle: String?,
    )

    private fun sendPhoto(hd: Boolean): Delivered {
        val tagged = CameraSendFixtures.taggedLargeJpeg(scratch, PHOTO_W, PHOTO_H)
        // Preconditions: the fixture really is that size and carries the tags the strip must remove.
        assertEquals("fixture size", PHOTO_W to PHOTO_H, pixelSize(tagged))
        val before = ExifInterface(ByteArrayInputStream(tagged))
        CameraSendFixtures.JPEG_TAGS.forEach { assertNotNull("the fixture has no $it", before.getAttribute(it)) }
        return deliver(hd) { store, id -> store.open(id).use { it.write(tagged) } }
    }

    private fun sendClip(hd: Boolean): Delivered {
        val tagged = CameraSendFixtures.taggedMp4(CLIP_W, CLIP_H)
        val source = File(scratch, "tagged.mp4").also { it.writeBytes(tagged) }
        assertEquals("fixture clip width", "1920", retrieve(source) { extractMetadata(KEY_WIDTH) })
        assertNotNull("the clip fixture has no location", retrieve(source) { extractMetadata(KEY_LOCATION) })
        return deliver(hd) { store, id ->
            CaptureStore.prepareVideoTemp(targetContext())
            store.videoTemp(id).writeBytes(tagged)
            store.sealVideo(id, store.videoTemp(id))
        }
    }

    private fun deliver(
        hd: Boolean,
        write: (CaptureStore, String) -> Unit,
    ): Delivered {
        val raw = sendRaw(hd, write)
        assertEquals("the send's answer", CaptureSendOutcome.Enqueued, raw.answer)
        awaitThat("the encrypted attachment message on the relay") { relay.opened().any { it is Content.Attachment } }
        val message = relay.opened().filterIsInstance<Content.Attachment>().single()
        assertEquals("the caption the peer reads", CAPTION, message.body)
        val pointer = message.attachments.single()
        // (1) upload/download boundary: a blob exists for this pointer.
        val blob = relay.blobs[pointer.attachmentId]
        assertNotNull("no blob uploaded for pointer ${pointer.attachmentId}", blob)
        assertEquals("objects on the relay", 1, relay.blobs.size)
        // (2) integrity: the stored ciphertext hashes to the pointer's digest.
        val digest = MessageDigest.getInstance("SHA-256").digest(checkNotNull(blob))
        assertTrue("digest mismatch: the blob does not hash to the pointer's digest", digest.contentEquals(pointer.digest))
        // (3) decryption, apart from the two above.
        val plain = decrypt(blob, pointer)
        // (7) nothing of the capture is left on the device.
        awaitThat("the capture deleted after the send") { captureFiles().isEmpty() }
        assertEquals("record temps after the send", emptyList<String>(), recordTempDir().list().orEmpty().toList())
        return Delivered(pointer, plain, raw.chatId, raw.chatTitle)
    }

    private fun decrypt(
        blob: ByteArray,
        pointer: AttachmentPointer,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val result =
            AttachmentCipher().decrypt(
                blob.size.toLong(),
                { ByteArrayInputStream(blob) },
                out,
                pointer.key,
                pointer.nonce,
                pointer.digest,
            )
        assertTrue("decrypt failed: $result", result is AttachmentDecryptResult.Decrypted)
        return out.toByteArray()
    }

    private fun sendRaw(
        hd: Boolean,
        write: (CaptureStore, String) -> Unit,
    ): Raw = runBlocking {
        val app = targetContext()
        val chat = ConversationFixture.conversation().copy(peerAci = mara.aci)
        MsgrDb.get(app).conversations.upsert(chat)
        val runtime = checkNotNull(Messaging.get(app)) { "no messaging runtime" }
        val store = CaptureStore(app)
        val id = store.newId()
        write(store, id)
        assertTrue("no capture before the send", captureFiles().isNotEmpty())
        val answered = CompletableDeferred<CaptureSendOutcome>()
        val plan = CaptureSendPlan(false, listOf(chat), emptyList(), hd = hd)
        runtime.attachments.sendCapture(id, plan, CAPTION, PhotoEdits.None, null, sink) { answered.complete(it.outcome) }
        Raw(withTimeout(SEND_TIMEOUT_MS) { answered.await() }, chat.id, chat.title)
    }

    private fun assertNoPhotoMetadata(jpeg: ByteArray) {
        val exif = ExifInterface(ByteArrayInputStream(jpeg))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it reached the peer", exif.getAttribute(it)) }
        assertNull("a location reached the peer", exif.latLong)
    }

    private fun pixelSize(jpeg: ByteArray): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        return bounds.outWidth to bounds.outHeight
    }

    // (6) The sink: no content, caption or recipient identity.

    private fun assertSinkHolds(
        delivered: Delivered,
        what: String,
    ) {
        val secrets = listOf(delivered.pointer.key, delivered.pointer.digest, delivered.pointer.nonce)
        val windows = delivered.plaintext.indices.step(WINDOW_STRIDE).map { start ->
            delivered.plaintext.copyOfRange(start, minOf(start + WINDOW, delivered.plaintext.size))
        }
        assertSinkHoldsNothingSecret(secrets + windows, delivered.chatId, delivered.chatTitle, what)
    }

    private fun assertSinkHoldsNothingSecret(
        binary: List<ByteArray>,
        chatId: String,
        chatTitle: String?,
        what: String,
    ) {
        val text = sink.lines.joinToString("\n")
        listOfNotNull(CAPTION, mara.aci, chatId, chatTitle).forEach {
            assertFalse("$what: the log sink holds \"$it\": $text", it in text)
        }
        binary.filter { it.size >= WINDOW }.forEach { bytes ->
            val hex = bytes.joinToString("") { "%02x".format(it) }
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            assertFalse("$what: the log sink holds hex bytes of the media or its key", hex in text)
            assertFalse("$what: the log sink holds base64 bytes of the media or its key", b64 in text)
        }
    }

    private fun awaitThat(
        what: String,
        done: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + SEND_TIMEOUT_MS
        while (!done()) {
            check(SystemClock.uptimeMillis() < deadline) { "$what: not within $SEND_TIMEOUT_MS ms" }
            SystemClock.sleep(POLL_MS)
        }
    }

    /** Records every log call as "tag/event[/ExceptionType]": the type, never a message, as the real Logger does. */
    private class RecordingSink : Logger {
        val lines = CopyOnWriteArrayList<String>()

        override fun info(tag: String, event: String) {
            lines += "$tag/$event"
        }

        override fun warn(tag: String, event: String) {
            lines += "$tag/$event"
        }

        override fun error(tag: String, event: String, throwable: Throwable) {
            lines += "$tag/$event/${throwable.javaClass.simpleName}"
        }
    }

    private companion object {
        const val CAPTION = "Lunch at Rosa’s"
        const val PHOTO_W = 4352
        const val PHOTO_H = 2448
        const val STANDARD_PHOTO_W = 2176
        const val STANDARD_PHOTO_H = 1224
        const val CLIP_W = 1920
        const val CLIP_H = 1080
        const val SEND_TIMEOUT_MS = 90_000L
        const val POLL_MS = 50L
        const val WINDOW = 16
        const val WINDOW_STRIDE = 4_099
        const val KEY_WIDTH = MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
        const val KEY_HEIGHT = MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
        const val KEY_LOCATION = MediaMetadataRetriever.METADATA_KEY_LOCATION
        val NOT_AN_IMAGE = ByteArray(64) { it.toByte() }
    }
}
