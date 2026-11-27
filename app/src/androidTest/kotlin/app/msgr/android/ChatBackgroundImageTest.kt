package app.msgr.android

import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ChatBackgroundImage
import app.msgr.core.conversation.ChatBackgroundStore
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * MSGR-29.1-ANDROID: what a picked photo becomes before it is stored as a chat background — a JPEG with no location
 * left, inside the store's size bound — and a pick that is no image is refused (IOException), which the route reports
 * and stores nothing for, unlike a cancelled pick, which never reaches here.
 */
@RunWith(AndroidJUnit4::class)
class ChatBackgroundImageTest {
    @Test
    fun aGpsTaggedPhotoIsStoredAsAJpegWithNoLocationInsideTheBound() {
        val photo = testAsset(GPS_TAGGED_ASSET)
        val gps = ExifInterface(ByteArrayInputStream(photo)).getAttribute(ExifInterface.TAG_GPS_LATITUDE)
        check(gps != null) { "the fixture lost its GPS tag" }

        val jpeg = ChatBackgroundImage.prepare { ByteArrayInputStream(photo) }

        assertTrue("not a JPEG", jpeg.isJpeg())
        assertTrue("${jpeg.size} bytes over the store's bound", jpeg.size <= ChatBackgroundStore.MAX_IMAGE_BYTES)
        val exif = ExifInterface(ByteArrayInputStream(jpeg))
        assertNull("latitude survived", exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull("longitude survived", exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE))
        val decoded = checkNotNull(ChatBackgroundImage.decode(jpeg)) { "the stored bytes do not decode" }
        assertTrue("edge ${decoded.width}x${decoded.height}", maxOf(decoded.width, decoded.height) <= 1600)
    }

    @Test
    fun aPickThatIsNoImageIsRefused() {
        val refused =
            runCatching { ChatBackgroundImage.prepare { ByteArrayInputStream("not a photo".toByteArray()) } }
                .exceptionOrNull()

        assertTrue("expected IOException, got $refused", refused is IOException)
    }
}
