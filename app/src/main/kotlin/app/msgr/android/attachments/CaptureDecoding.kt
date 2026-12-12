package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream

/** The long edge the review's on-screen copy of a capture is decoded at (MSGR-31.19-ANDROID). */
internal const val REVIEW_EDGE = 2048

/**
 * The capture's JPEG decoded at most [maxEdge] pixels on its long side and turned upright by its EXIF orientation;
 * null when the bytes are not an image. The review's preview and the send's flattener (MSGR-31.22-ANDROID) both decode
 * through here, so they agree on what "upright" is.
 */
internal fun decodeCapture(
    bytes: ByteArray,
    maxEdge: Int = REVIEW_EDGE,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val decoded =
        bounds
            .takeIf { it.outWidth > 0 && it.outHeight > 0 }
            ?.let { captureSampleSize(it.outWidth, it.outHeight, maxEdge) }
            ?.let { sample -> BitmapFactory.Options().apply { inSampleSize = sample } }
            ?.let { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            ?: return null
    val degrees = ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees
    return if (degrees == 0) decoded else turned(decoded, degrees)
}

/**
 * [decoded] turned by [degrees], the unturned bitmap freed at once rather than at the next GC: the HD flatten
 * allocates its output beside the upright copy, and ImageSanitizer sizes an original-size decode for two full bitmaps
 * at a time, never three.
 */
private fun turned(
    decoded: Bitmap,
    degrees: Int,
): Bitmap {
    val turn = Matrix().apply { postRotate(degrees.toFloat()) }
    val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, turn, true)
    if (upright !== decoded) decoded.recycle()
    return upright
}

/** The power-of-two sample that brings a [width] x [height] image to at most [maxEdge] on its long side. */
internal fun captureSampleSize(
    width: Int,
    height: Int,
    maxEdge: Int,
): Int {
    var sample = 1
    while (maxOf(width, height) / sample > maxEdge) sample *= 2
    return sample
}
