// The fixture's sizes, its stroke's points and the sample positions are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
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

/**
 * MSGR-31.22-ANDROID AC3, end to end through the production send: a tagged JPEG of four solid quadrants (EXIF
 * orientation 6, so the upright decode matters) carrying Square, one turn and one thick warn-1 stroke goes through
 * [app.msgr.android.messaging.AttachmentRuntime.sendCapture] over [ShareRelay]. What the peer gets is read in three named
 * steps — the blob is on the relay (DOWNLOAD), it hashes to the pointer's digest (DIGEST), it opens with the pointer's key
 * (DECRYPT) — then judged as the flattened image: a JPEG, square at the plan's size, its quadrants moved one place
 * clockwise, the stroke's pixel warn-1 and an off-stroke pixel not, and no EXIF or location. A second case sends the
 * same capture with no edits and gets the photo's own portrait shape, so the edits are what changed the output.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendEditFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val scratch = File(targetContext().cacheDir, "camera-send-edit").also { it.mkdirs() }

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

    /** Square, one turn clockwise, and a thick warn-1 stroke down the middle of the UPRIGHT photo (source frame). */
    private val edits =
        PhotoEdits.None
            .withCrop(CropRatio.Square)
            .rotated()
            .withStroke(EditEntry.Stroke(listOf(NormPoint(0.5f, 0.1f), NormPoint(0.5f, 0.9f)), PenWidth.Thick, PenColour.Warn1))

    @Test
    fun editsMadeThenSendArriveAsTheFlattenedImageWithNoExif() {
        val tagged = CameraSendFixtures.quadrantJpeg(scratch, STORED_W, STORED_H, ExifInterface.ORIENTATION_ROTATE_90)
        val before = ExifInterface(ByteArrayInputStream(tagged))
        CameraSendFixtures.JPEG_TAGS.forEach { assertTrue("the fixture has no $it", before.getAttribute(it) != null) }

        val delivered = deliver(tagged, edits)

        assertTrue("the delivered attachment is not a JPEG", delivered.isJpeg())
        // The plan for the upright photo: 900x1200 turned once is 1200x900, Square keeps its shorter side.
        val plan = FlattenPlan.of(STORED_H, STORED_W, edits)
        assertEquals("the delivered size is the plan's", plan.outputW to plan.outputH, photoSize(delivered))
        assertEquals("the delivered image is square", 900 to 900, photoSize(delivered))
        val photo = decodePhoto(delivered)
        val q = CameraSendFixtures.QUADRANTS
        // Stored red green / blue yellow, turned upright by EXIF 6: blue red / yellow green; one more turn: yellow blue / green red.
        val (topLeft, topRight, bottomLeft, bottomRight) = quadrantCentres(photo)
        assertNearColour("top-left", q[3], topLeft, QUADRANT_TOLERANCE)
        assertNearColour("top-right", q[2], topRight, QUADRANT_TOLERANCE)
        assertNearColour("bottom-left", q[1], bottomLeft, QUADRANT_TOLERANCE)
        assertNearColour("bottom-right", q[0], bottomRight, QUADRANT_TOLERANCE)
        // The stroke runs horizontally through the output's middle row; the rows well above it are plain photo.
        assertNearColour("on the stroke", CameraSendDimens.pen(PenColour.Warn1).toArgb(), photo.getPixel(300, 450), STROKE_TOLERANCE)
        assertFarFromColour("off the stroke", CameraSendDimens.pen(PenColour.Warn1).toArgb(), photo.getPixel(225, 300), STROKE_TOLERANCE)
        val exif = ExifInterface(ByteArrayInputStream(delivered))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it reached the peer", exif.getAttribute(it)) }
        assertNull("a location reached the peer", exif.latLong)
    }

    @Test
    fun theSamePhotoSentWithNoEditsKeepsItsOwnPortraitShape() {
        val tagged = CameraSendFixtures.quadrantJpeg(scratch, STORED_W, STORED_H, ExifInterface.ORIENTATION_ROTATE_90)

        val delivered = deliver(tagged, PhotoEdits.None)

        assertEquals("with no edits the photo keeps its upright size", STORED_H to STORED_W, photoSize(delivered))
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
        runtime.attachments.sendCapture(id, plan, CAPTION, list, null) { answered.complete(it.outcome) }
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
        const val CAPTION = "Lunch at Rosa’s"

        /** Stored 1200x900, shown by EXIF 6 as 900x1200. */
        const val STORED_W = 1200
        const val STORED_H = 900
        const val SEND_TIMEOUT_MS = 90_000L
        const val POLL_MS = 50L
    }
}
