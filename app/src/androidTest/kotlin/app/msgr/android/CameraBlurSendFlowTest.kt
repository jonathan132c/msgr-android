// The fixture's geometry and the byte-window sizes are literal test numbers.
@file:Suppress("MagicNumber")

package app.msgr.android

import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureEditFlattener
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.MlKitFaceFinder
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.camera.PhotoEdits
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/**
 * MSGR-31.9-ANDROID AC5, end to end through the production send over [ShareRelay]: the two-faces fixture, stored the way
 * a phone hands it over (EXIF orientation 6, GPS and device tags), has its faces found by the REAL on-device detector;
 * the resulting areas go through [app.msgr.android.messaging.AttachmentRuntime.sendCapture]. What the peer receives is
 * read in three named steps (DOWNLOAD, DIGEST, DECRYPT) and then judged: it EQUALS the locally flattened blurred image
 * (within JPEG's re-encode), each face area differs from the unblurred photo, no EXIF or location reached the peer, and
 * with a [NetworkTapRule] installed no request left the device except the encrypted relay send — the blob is ciphertext
 * (not a JPEG, none of the plaintext's bytes), and no request carries an area's coordinates or the word "face". The tap's
 * positive control pins it on its signal.
 */
@RunWith(AndroidJUnit4::class)
class CameraBlurSendFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val tap = NetworkTapRule()
    private val scratch = File(targetContext().cacheDir, "camera-blur-send").also { it.mkdirs() }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(tap)
            .around(FreshMsgrDbRule())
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

    private fun face() = EditTextFace.display(targetContext())

    @Test
    fun blurredSendArrivesAsTheFlattenedBlurredImageWithNoExifAndNoOtherRequest() {
        val tagged = CameraSendFixtures.taggedTwoFacesJpeg(scratch)
        val upright = BlurPixels.upright(tagged)
        val found = runBlocking { withTimeout(DETECT_TIMEOUT_MS) { MlKitFaceFinder(timeoutMs = DETECT_TIMEOUT_MS).find(upright) } }
        val areas = checkNotNull(found) { "the detector failed or timed out" }
        assertEquals("faces the detector found on the upright decode", 2, areas.size)
        val edits = PhotoEdits.None.withBlurs(areas)

        val delivered = relay.sendPhoto(tagged, edits)

        assertTrue("the delivered attachment is not a JPEG", delivered.isJpeg())
        val photo = decodePhoto(delivered)
        val flattened = decodePhoto(CaptureEditFlattener.flatten(tagged, edits, CaptureQuality.Standard, face()))
        assertEquals("the delivered size is the flattened size", flattened.width to flattened.height, photo.width to photo.height)
        val mean = BlurPixels.meanDifference(flattened, photo)
        assertTrue("the delivered image differs from the flattened one by $mean per channel", mean < BlurPixels.MEAN_TOLERANCE)
        areas.forEachIndexed { i, area ->
            val region = BlurPixels.area(upright, area, inset = 1)
            val gap = BlurPixels.meanDifference(upright, photo, region)
            assertTrue("face #$i of the delivered image is blurred: mean difference from the original $gap", gap > BlurPixels.BLUR_MIN_MEAN)
        }
        val exif = ExifInterface(ByteArrayInputStream(delivered))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it reached the peer", exif.getAttribute(it)) }
        assertNull("a location reached the peer", exif.latLong)

        assertOnlyTheEncryptedRelaySendLeft(delivered, areas.map { it.left to it.top })
    }

    @Test
    fun theSamePhotoSentWithNoBlurHasNoBlurredFaces() {
        val tagged = CameraSendFixtures.taggedTwoFacesJpeg(scratch)
        val upright = BlurPixels.upright(tagged)

        val photo = decodePhoto(relay.sendPhoto(tagged, PhotoEdits.None))

        CameraSendFixtures.twoFacesTruth.forEachIndexed { i, face ->
            val gap = BlurPixels.meanDifference(upright, photo, BlurPixels.area(upright, face, inset = 1))
            assertTrue("face #$i of an unedited send matches the original within JPEG: $gap", gap < BlurPixels.MEAN_TOLERANCE)
        }
    }

    /** The control first, then the claims: nothing but the relay was asked, and no request holds the faces' data. */
    private fun assertOnlyTheEncryptedRelaySendLeft(
        plaintext: ByteArray,
        corners: List<Pair<Float, Float>>,
    ) {
        assertEquals("requests outside the relay", emptyList<java.net.URI>(), tap.outsideRelay)
        tap.positiveControl()

        val blob = relay.blobs.values.single()
        assertFalse("the uploaded blob is a JPEG, not ciphertext", blob.isJpeg())
        assertTrue("the plaintext's first bytes appear in a request", relay.carrying(plaintext.copyOf(64)).isEmpty())
        assertTrue("a request carries the word face", relay.carrying("face".toByteArray()).isEmpty())
        corners.forEach { (x, y) ->
            listOf(x, y).forEach { value ->
                val text = value.toString().take(6).toByteArray()
                assertTrue("a request carries the coordinate text ${String(text)}", relay.carrying(text).isEmpty())
            }
        }
        val puts = relay.bodies.map { it.first }.filter { it.startsWith("PUT /blobs/") }
        assertEquals("the only object-store request is the one blob PUT", 1, puts.size)
    }

    private companion object {
        /** The first ML Kit run loads its model; every wait on the detector is bounded by this. */
        const val DETECT_TIMEOUT_MS = 60_000L
    }
}
