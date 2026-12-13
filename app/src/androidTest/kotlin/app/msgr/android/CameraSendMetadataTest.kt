package app.msgr.android

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.CameraSendFixtures.METADATA_BOXES
import app.msgr.android.CameraSendFixtures.PLANTED_YEAR
import app.msgr.android.CameraSendFixtures.retrieve
import app.msgr.android.attachments.CaptureMediaStripper
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.core.attachments.Mp4Metadata
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * MSGR-31.19-ANDROID AC4's stripping half and task 8's standard size, on a device: the production
 * [CaptureMediaStripper] over [CameraSendFixtures]' captures that really carry the metadata, read back with
 * ExifInterface (the photo) and MediaMetadataRetriever plus :core's box walker (the clip). PRECONDITIONS fail the test
 * if a fixture does not carry what it claims, so it can never pass vacuously. The end-to-end half — the same bytes
 * decrypted from the relay's payload after a real send — is CameraSendFlowTest.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendMetadataTest {
    private val store = CaptureStore(targetContext())
    private val scratch = File(targetContext().cacheDir, "camera-send-metadata").also { it.mkdirs() }

    @After
    fun clean() {
        scratch.deleteRecursively()
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }

    private fun newId() = UUID.randomUUID().toString()

    @Test
    fun aPhotoWithGpsDeviceAndTimestampTagsLeavesWithNoneOfThem() {
        val tagged = CameraSendFixtures.taggedJpeg(scratch)
        val before = ExifInterface(ByteArrayInputStream(tagged))
        // The precondition: the fixture carries every tag the test says the strip removes.
        CameraSendFixtures.JPEG_TAGS.forEach { assertNotNull("the fixture has no $it", before.getAttribute(it)) }
        val id = newId()
        store.open(id).use { it.write(tagged) }

        val stripped = CaptureMediaStripper(store).strip(id)

        val bytes = store.read(id)
        val after = ExifInterface(ByteArrayInputStream(bytes))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it survived the strip", after.getAttribute(it)) }
        assertFalse("the clip flag", stripped.video)
        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "the photo does not decode" }
        assertEquals("pixel width kept in the options", bitmap.width, stripped.options.width)
        assertEquals("pixel height kept in the options", bitmap.height, stripped.options.height)
    }

    @Test
    fun aClipWithALocationBoxAndACreationTimeLeavesWithNeitherAndStillPlays() {
        val out = stripClip(CameraSendFixtures.taggedMp4())

        assertEquals("a clip within the standard size keeps its width", "64", width(out))
        assertEquals("a clip within the standard size keeps its height", "64", height(out))
    }

    /**
     * Task 8: a 1080p clip leaves at the standard 1280x720 (its video re-encoded), still clean, still with sound.
     * Red before the scaler: the re-mux alone kept 1920x1080.
     */
    @Test
    fun aClipLargerThanTheStandardSizeLeavesAt1280x720() {
        val out = stripClip(CameraSendFixtures.taggedMp4(FULL_HD_WIDTH, FULL_HD_HEIGHT))

        assertEquals("the sent clip's width", "1280", width(out))
        assertEquals("the sent clip's height", "720", height(out))
    }

    /** Seals [tagged] as a capture, checks the fixture's preconditions, strips it and checks what came out. */
    private fun stripClip(tagged: ByteArray): File {
        val id = newId()
        val clip = File(scratch, "tagged.mp4").also { it.writeBytes(tagged) }
        // The precondition: the fixture really carries a location and a creation time, by two independent readers.
        val fixtureBoxes = Mp4Metadata.boxes(clip)
        assertTrue("no udta box in the fixture: $fixtureBoxes", "moov/udta" in fixtureBoxes)
        val fixtureLocation = retrieve(clip) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) }
        assertNotNull("MediaMetadataRetriever sees no location in the fixture", fixtureLocation)
        val fixtureDate = retrieve(clip) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE) }
        assertNotNull("MediaMetadataRetriever sees no date in the fixture", fixtureDate)
        assertThrowsIo("the fixture is already clean") { Mp4Metadata.requireClean(clip) }
        CaptureStore.prepareVideoTemp(targetContext())
        clip.copyTo(store.videoTemp(id), overwrite = true)
        store.sealVideo(id, store.videoTemp(id))

        val stripped = CaptureMediaStripper(store).strip(id)

        assertTrue("the clip flag", stripped.video)
        val out = File(scratch, "stripped.mp4")
        store.openVideo(id).use { input -> out.outputStream().use { input.copyTo(it) } }
        assertCleanAndPlayable(out)
        assertEquals("the plaintext temps left behind", emptyList<String>(), recordTempDir().list().orEmpty().toList())
        return out
    }

    private fun width(file: File) = retrieve(file) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) }

    private fun height(file: File) = retrieve(file) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) }

    private fun assertThrowsIo(
        message: String,
        block: () -> Unit,
    ) {
        val failed = runCatching(block).exceptionOrNull() is IOException
        assertTrue(message, failed)
    }

    companion object {
        private const val FULL_HD_WIDTH = 1920
        private const val FULL_HD_HEIGHT = 1080

        /** No metadata box, location or planted time; still a video with sound and a length. */
        fun assertCleanAndPlayable(out: File) {
            Mp4Metadata.requireClean(out)
            val boxes = Mp4Metadata.boxes(out)
            assertTrue("a metadata box survived: $boxes", boxes.none { path -> METADATA_BOXES.any { it in path } })
            assertNull("a location survived", retrieve(out) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) })
            val date = retrieve(out) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE) }
            assertTrue("the planted creation time survived: $date", date == null || !date.startsWith(PLANTED_YEAR))
            assertEquals("still a video", "yes", retrieve(out) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) })
            assertEquals("still has sound", "yes", retrieve(out) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) })
            val duration = retrieve(out) { extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) }?.toLongOrNull() ?: 0L
            assertTrue("the clip lost its length: $duration ms", duration > 0)
        }
    }
}
