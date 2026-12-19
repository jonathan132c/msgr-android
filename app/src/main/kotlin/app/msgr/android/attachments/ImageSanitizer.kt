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
 *
 * A rotated photo briefly needs two full-size bitmaps (Bitmap.createBitmap reads the source while it writes the copy),
 * so the source is recycled the moment the copy exists, and an OutOfMemoryError retries once at [RETRY_MAX_EDGE]
 * before the photo fails like any other unreadable attachment — an IOException, never a crash (MSGR-11.22-ANDROID).
 */
object ImageSanitizer {
    /** JPEG quality of every sent photo (the ticket's 85). */
    const val QUALITY = 85

    /** The longest edge a sent photo keeps, at most; larger photos are downsampled by a power of two. */
    const val MAX_EDGE = 4096

    /** The longest edge of the one retry after an OutOfMemoryError: a quarter of the pixels of [MAX_EDGE]. */
    const val RETRY_MAX_EDGE = MAX_EDGE / 2

    /** The "edge" of an original-size decode: no bound, so [AttachmentBitmaps.sampleSize] answers 1. */
    const val ORIGINAL_EDGE = Int.MAX_VALUE

    /**
     * The most pixels an original-size decode may declare: 32 MiP, 128 MiB of ARGB_8888 per bitmap, so a rotated
     * photo's two-bitmap peak stays at 256 MiB. Bitmap pixels live in the native heap since API 26, where the
     * low-memory killer can end the process before any OutOfMemoryError is thrown, so the bound is checked before
     * decoding.
     */
    const val ORIGINAL_MAX_PIXELS: Long = 8_192L * 4_096L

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

    /**
     * What a capture sent from the camera must lose (MSGR-31.19-ANDROID): the [LOCATION_TAGS] plus the device
     * (Make, Model, Software, serial numbers, the maker note, the lens) and every timestamp (DateTime, the digitised
     * time, the offsets and sub-seconds, the unique image id).
     */
    val METADATA_TAGS: List<String> =
        LOCATION_TAGS +
            listOf(
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_SOFTWARE,
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_DATETIME_DIGITIZED,
                ExifInterface.TAG_OFFSET_TIME,
                ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
                ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
                ExifInterface.TAG_SUBSEC_TIME,
                ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
                ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
                ExifInterface.TAG_MAKER_NOTE,
                ExifInterface.TAG_IMAGE_UNIQUE_ID,
                ExifInterface.TAG_BODY_SERIAL_NUMBER,
                ExifInterface.TAG_CAMERA_OWNER_NAME,
                ExifInterface.TAG_LENS_MAKE,
                ExifInterface.TAG_LENS_MODEL,
                ExifInterface.TAG_LENS_SERIAL_NUMBER,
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

    /**
     * Re-encodes the image [open] reads (it is opened three times, five on the retry); throws IOException when it
     * cannot, including when the photo does not fit in memory even at [RETRY_MAX_EDGE].
     */
    fun sanitize(open: () -> InputStream): Sanitized {
        val rotation = rotationDegrees(open)
        // Catching OutOfMemoryError is deliberate (MSGR-11.22-ANDROID): the bitmaps that failed to allocate are this
        // call's own and are released on the way out, so the heap is usable again and one smaller try is safe.
        return try {
            encode(MAX_EDGE, rotation, open)
        } catch (_: OutOfMemoryError) {
            try {
                encode(RETRY_MAX_EDGE, rotation, open)
            } catch (e: OutOfMemoryError) {
                throw IOException("photo too large to re-encode", e)
            }
        }
    }

    /**
     * HD on (MSGR-31.7-ANDROID): the same re-encode as [sanitize] but at the photo's own size — decoded with no edge
     * bound (inSampleSize 1), turned upright, JPEG [QUALITY] in memory, then the same location check. A photo that does
     * not fit in memory at full size is an IOException ("could not be sent", the capture kept): there is NO silent
     * fallback to [RETRY_MAX_EDGE] here, because quietly sending a smaller photo would contradict the user's HD choice.
     * A photo declaring more than [ORIGINAL_MAX_PIXELS] fails the same way before any pixel is decoded.
     */
    fun sanitizeOriginal(open: () -> InputStream): Sanitized {
        requireFitsOriginal(open)
        val rotation = rotationDegrees(open)
        return try {
            encode(ORIGINAL_EDGE, rotation, open)
        } catch (e: OutOfMemoryError) {
            throw IOException("photo too large to send at original size", e)
        }
    }

    /** Whether an original-size decode of [pixels] declared pixels stays within [ORIGINAL_MAX_PIXELS]. Pure. */
    internal fun fitsOriginal(pixels: Long): Boolean = pixels <= ORIGINAL_MAX_PIXELS

    /** Throws when the image [open] reads declares no size or more than [ORIGINAL_MAX_PIXELS]; a bounds-only read. */
    private fun requireFitsOriginal(open: () -> InputStream) {
        val declared = AttachmentBitmaps.declaredPixels(open) ?: throw IOException("decode failed")
        if (!fitsOriginal(declared)) throw IOException("photo too large to send at original size")
    }

    /**
     * Decodes at [maxEdge], turns upright, compresses and checks no location survived; holds at most two bitmaps, and
     * both only while Bitmap.createBitmap copies one into the other.
     */
    private fun encode(
        maxEdge: Int,
        rotation: Int,
        open: () -> InputStream,
    ): Sanitized {
        val decoded = AttachmentBitmaps.decode(maxEdge, open) ?: throw IOException("decode failed")
        val upright = turnUpright(decoded, rotation)
        val width = upright.width
        val height = upright.height
        val out = ByteArrayOutputStream()
        val written =
            try {
                upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            } finally {
                upright.recycle()
            }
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

    /** Throws when [jpeg] still carries any [METADATA_TAGS] entry (a location, a device or a time). */
    fun requireNoMetadata(jpeg: ByteArray) {
        val exif = ExifInterface(ByteArrayInputStream(jpeg))
        val left = METADATA_TAGS.filter { exif.getAttribute(it) != null }
        if (left.isNotEmpty()) throw IOException("photo metadata survived re-encoding")
    }

    /**
     * The clockwise turn the image [open] reads needs to be upright, from its EXIF orientation (0 for none, unknown
     * or unreadable data). Shared with AvatarImage (MSGR-2.16-ANDROID); opens the image once.
     */
    internal fun rotationDegrees(open: () -> InputStream): Int = open().use { ExifInterface(it).rotationDegrees }

    /**
     * [bitmap] turned by [degrees]; [degrees] 0 answers [bitmap] itself. A rotated copy recycles [bitmap] as soon as it
     * exists — or when the copy fails to allocate — so the two full-size bitmaps never outlive Bitmap.createBitmap
     * (MSGR-11.22-ANDROID). Shared with AvatarImage (MSGR-2.16-ANDROID).
     */
    internal fun turnUpright(
        bitmap: Bitmap,
        degrees: Int,
    ): Bitmap {
        if (degrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        var turned: Bitmap? = null
        try {
            turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            return turned
        } finally {
            // createBitmap may hand back its source when nothing changes; only a separate source is released.
            if (turned !== bitmap) bitmap.recycle()
        }
    }
}
