// The fixture's sizes, the text's place and the colour thresholds are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureEditFlattener
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.PhotoEditPainter
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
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
import kotlin.math.abs

/**
 * MSGR-31.23-ANDROID AC1's Send clause, end to end through the production send: a tagged JPEG (EXIF orientation 6 plus
 * GPS and device tags) carrying one text item "MM" goes through
 * [app.msgr.android.messaging.AttachmentRuntime.sendCapture] over [ShareRelay]. What the peer gets is read in three named
 * steps — the blob is on the relay (DOWNLOAD), it hashes to the pointer's digest (DIGEST), it opens with the pointer's key
 * (DECRYPT) — then judged: it EQUALS the flattened image (the same flatten run locally, within JPEG's re-encode), text-ink
 * pixels sit inside the text's measured box and none outside it, a control send with no edits has none there, and no EXIF
 * or location reached the peer.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendTextFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val scratch = File(targetContext().cacheDir, "camera-send-text").also { it.mkdirs() }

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

    private val edits = PhotoEdits.None.withText(EditEntry.Text(1L, "MM", NormPoint(0.5f, 0.5f), 3f))

    @Test
    fun textAddedThenSendArrivesAsTheFlattenedImageWithTheTextAndNoExif() {
        val tagged = CameraSendFixtures.quadrantJpeg(scratch, STORED_W, STORED_H, ExifInterface.ORIENTATION_ROTATE_90)

        val delivered = deliver(tagged, edits)

        assertTrue("the delivered attachment is not a JPEG", delivered.isJpeg())
        val photo = decodePhoto(delivered)
        val expected = decodePhoto(CaptureEditFlattener.flatten(tagged, edits, CaptureQuality.Standard, face()))
        assertEquals("the delivered size is the flattened size", expected.width to expected.height, photo.width to photo.height)
        val mean = meanChannelDifference(expected, photo)
        assertTrue("the delivered image differs from the flattened one by $mean per channel", mean < MEAN_TOLERANCE)

        val inside = inkPixels(photo, textBox(photo))
        assertTrue("text ink inside the text's box: $inside pixels", inside > MIN_INK_PIXELS)
        assertEquals("text ink outside the box (top-left corner)", 0, inkPixels(photo, android.graphics.RectF(0f, 0f, 60f, 60f)))
        val exif = ExifInterface(ByteArrayInputStream(delivered))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it reached the peer", exif.getAttribute(it)) }
        assertNull("a location reached the peer", exif.latLong)
    }

    @Test
    fun theSamePhotoSentWithNoEditsHasNoTextInkWhereTheTextWouldBe() {
        val tagged = CameraSendFixtures.quadrantJpeg(scratch, STORED_W, STORED_H, ExifInterface.ORIENTATION_ROTATE_90)

        val photo = decodePhoto(deliver(tagged, PhotoEdits.None))

        assertEquals("text ink in the control", 0, inkPixels(photo, textBox(photo)))
    }

    private fun face() = EditTextFace.display(targetContext())

    /** The text's box in the delivered photo's pixels (the plan is the identity: no crop or turn). */
    private fun textBox(photo: Bitmap): android.graphics.RectF {
        val plan = FlattenPlan.of(photo.width, photo.height, edits)
        return PhotoEditPainter.textBounds(edits.texts.single(), plan, minOf(photo.width, photo.height).toFloat(), face())
    }

    private fun inkPixels(
        photo: Bitmap,
        box: android.graphics.RectF,
    ): Int {
        var count = 0
        for (y in box.top.toInt().coerceAtLeast(0)..box.bottom.toInt().coerceAtMost(photo.height - 1)) {
            for (x in box.left.toInt().coerceAtLeast(0)..box.right.toInt().coerceAtMost(photo.width - 1)) {
                val p = photo.getPixel(x, y)
                if (android.graphics.Color.red(p) > INK_MIN && android.graphics.Color.green(p) > INK_MIN && android.graphics.Color.blue(p) > INK_MIN) count++
            }
        }
        return count
    }

    private fun meanChannelDifference(
        a: Bitmap,
        b: Bitmap,
    ): Double {
        var total = 0L
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                val p = a.getPixel(x, y)
                val q = b.getPixel(x, y)
                total += abs(android.graphics.Color.red(p) - android.graphics.Color.red(q)) +
                    abs(android.graphics.Color.green(p) - android.graphics.Color.green(q)) +
                    abs(android.graphics.Color.blue(p) - android.graphics.Color.blue(q))
            }
        }
        return total.toDouble() / (a.width.toLong() * a.height * 3)
    }

    /** Sends [tagged] with [list] and returns the blob's plaintext after the three named steps and the after-send checks. */
    private fun deliver(
        tagged: ByteArray,
        list: PhotoEdits,
    ): ByteArray = runBlocking {
        val app = targetContext()
        val chat = ConversationFixture.conversation().copy(peerAci = mara.aci)
        MsgrDb.get(app).conversations.upsert(chat)
        val runtime = checkNotNull(Messaging.get(app)) { "no messaging runtime" }
        val store = CaptureStore(app)
        val id = store.newId()
        store.open(id).use { it.write(tagged) }
        val answered = CompletableDeferred<CaptureSendOutcome>()
        val plan = CaptureSendPlan(false, listOf(chat), emptyList())
        runtime.attachments.sendCapture(id, plan, null, list, null) { answered.complete(it.outcome) }
        assertEquals("the send's answer", CaptureSendOutcome.Enqueued, withTimeout(SEND_TIMEOUT_MS) { answered.await() })

        awaitThat("the encrypted attachment message on the relay") { relay.opened().any { it is Content.Attachment } }
        val pointer = relay.opened().filterIsInstance<Content.Attachment>().single().attachments.single()
        // (1) DOWNLOAD: the blob the pointer names answers and is not empty.
        val blob = relay.blobs[pointer.attachmentId]
        assertTrue("DOWNLOAD: no blob on the relay for pointer ${pointer.attachmentId}", blob != null && blob.isNotEmpty())
        // (2) DIGEST: the ciphertext hashes to the pointer's digest.
        val digest = MessageDigest.getInstance("SHA-256").digest(checkNotNull(blob))
        assertTrue("DIGEST: the blob does not hash to the pointer's digest", digest.contentEquals(pointer.digest))
        // (3) DECRYPT: the pointer's key opens it.
        val plain = decrypt(blob, pointer)
        awaitThat("the capture deleted after the send") { captureFiles().isEmpty() }
        assertEquals("record temps after the send", emptyList<String>(), recordTempDir().list().orEmpty().toList())
        plain
    }

    private fun decrypt(
        blob: ByteArray,
        pointer: AttachmentPointer,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val result = AttachmentCipher().decrypt(blob.size.toLong(), { ByteArrayInputStream(blob) }, out, pointer.key, pointer.nonce, pointer.digest)
        assertTrue("DECRYPT: $result", result is AttachmentDecryptResult.Decrypted)
        return out.toByteArray()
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

    private companion object {
        /** Stored 1200x900, shown by EXIF 6 as 900x1200. */
        const val STORED_W = 1200
        const val STORED_H = 900
        const val SEND_TIMEOUT_MS = 90_000L
        const val POLL_MS = 50L

        /** The mean per-channel gap a second JPEG pass may add (the strip re-encodes the flatten's q100 at 85). */
        const val MEAN_TOLERANCE = 6.0
        const val INK_MIN = 215
        const val MIN_INK_PIXELS = 200
    }
}
