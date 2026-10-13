package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.content.AttachmentPointer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Every photo is re-encoded before it is sent (MSGR-5.4-ANDROID): decoded with BitmapFactory (bounded with
 * inSampleSize, so a 50-megapixel photo cannot exhaust memory), turned upright by its EXIF orientation, then
 * Bitmap.compress(JPEG, 85) into memory — which writes pixels only, so ALL metadata, GPS included, is gone. The result
 * is then read back with ExifInterface and refused if any location tag survived, so a regression fails loudly instead
 * of leaking a location. The re-encoded photo never touches disk: it is handed on as an in-memory [Sanitized] source.
 */
object ImageSanitizer {
    /** JPEG quality of every sent photo (the ticket's 85). */
    const val QUALITY = 85

    /** The longest edge a sent photo keeps, at most; larger photos are downsampled by a power of two. */
    const val MAX_EDGE = 4096

    /** Every tag that can locate a photo: the GPS IFD, plus the original capture time AC3 names. */
    val LOCATION_TAGS: List<String> =
        listOf(
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_AREA_INFORMATION,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_GPS_DEST_LATITUDE,
            ExifInterface.TAG_GPS_DEST_LONGITUDE,
            ExifInterface.TAG_DATETIME_ORIGINAL,
        )

    /** A re-encoded JPEG held in memory, with its pixel size. */
    class Sanitized(
        private val bytes: ByteArray,
        val width: Int,
        val height: Int,
    ) : AttachmentSource {
        override val size: Long get() = bytes.size.toLong()
        override val contentType: String = AttachmentPointer.JPEG_CONTENT_TYPE
        override val fileName: String? = null

        override fun open(): InputStream = ByteArrayInputStream(bytes)

        override fun toString(): String = "Sanitized(${width}x$height)"
    }

    /** Re-encodes the image [open] reads (it is opened three times); throws IOException when it cannot. */
    fun sanitize(open: () -> InputStream): Sanitized {
        val rotation = open().use { ExifInterface(it).rotationDegrees }
        val decoded = AttachmentBitmaps.decode(MAX_EDGE, open) ?: throw IOException("decode failed")
        val upright = rotate(decoded, rotation)
        val out = ByteArrayOutputStream()
        val written = upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        val width = upright.width
        val height = upright.height
        upright.recycle()
        if (decoded !== upright) decoded.recycle()
        if (!written) throw IOException("JPEG encode failed")
        val bytes = out.toByteArray()
        requireNoLocation(bytes)
        return Sanitized(bytes, width, height)
    }

    /** Throws when [jpeg] still carries any [LOCATION_TAGS] entry. */
    fun requireNoLocation(jpeg: ByteArray) {
        val exif = ExifInterface(ByteArrayInputStream(jpeg))
        val left = LOCATION_TAGS.filter { exif.getAttribute(it) != null }
        if (left.isNotEmpty()) throw IOException("location metadata survived re-encoding")
    }

    private fun rotate(
        bitmap: Bitmap,
        degrees: Int,
    ): Bitmap {
        if (degrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
