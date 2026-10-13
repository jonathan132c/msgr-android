package app.msgr.android

import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * MSGR-5.4-ANDROID AC3: a JPEG carrying GPS EXIF goes through the real send preparation (ImageSanitizer's re-encode)
 * and the real uploader into the app's real outbox directory; the ENCRYPTED outbox file, decrypted here with the
 * pointer's key, has no GPS latitude, longitude or original capture time — and is still a JPEG.
 */
@RunWith(AndroidJUnit4::class)
class AttachmentExifStripTest {
    @get:Rule
    val attachments = FreshAttachmentsRule()

    private val tags =
        listOf(ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_DATETIME_ORIGINAL)

    @Test
    fun theSentOutboxFileHasNoLocationOrCaptureTime() {
        val original = testAsset(GPS_TAGGED_ASSET)
        // Precondition: the asset really carries the tags, so the check below cannot pass vacuously.
        val before = ExifInterface(ByteArrayInputStream(original))
        tags.forEach { assertNotNull("the test asset lacks $it", before.getAttribute(it)) }
        assertNotNull("the test asset has no lat/long", before.latLong)

        val store = EncryptedAttachmentStore(targetContext())
        val server = FakeAttachmentServer()
        val photo = ImageSanitizer.sanitize { ByteArrayInputStream(original) }
        val result =
            AttachmentUploader(server, server, store.outboxDir).upload(
                photo,
                AttachmentOptions(width = photo.width, height = photo.height),
            )

        check(result is AttachmentUploadResult.Uploaded) { "upload result $result" }
        val outbox = File(store.outboxDir, result.outboxFileName)
        assertTrue("no encrypted outbox file at $outbox", outbox.isFile)
        val ciphertext = outbox.readBytes()
        assertTrue("the outbox file is a plaintext JPEG", !ciphertext.isJpeg())
        val plaintext = ByteArrayOutputStream()
        val pointer = result.pointer
        val opened =
            AttachmentCipher().decrypt(
                ciphertext.size.toLong(),
                { ciphertext.inputStream() },
                plaintext,
                pointer.key,
                pointer.nonce,
                pointer.digest,
            )
        assertEquals("outbox file decrypts", AttachmentDecryptResult.Decrypted(pointer.size), opened)
        val sent = plaintext.toByteArray()
        assertTrue("the sent photo is not a JPEG", sent.isJpeg())
        val after = ExifInterface(ByteArrayInputStream(sent))
        tags.forEach { assertNull("$it survived the re-encode: ${after.getAttribute(it)}", after.getAttribute(it)) }
        assertNull("a location survived the re-encode", after.latLong)
        assertEquals("pointer content type", "image/jpeg", pointer.contentType)
    }
}
