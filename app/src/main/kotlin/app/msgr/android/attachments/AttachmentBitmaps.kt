package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.InputStream

/** Decodes photos for the screen (MSGR-5.4-ANDROID), bounded so a large photo cannot exhaust memory. In memory only. */
object AttachmentBitmaps {
    /** The image [open] reads, downsampled by a power of two until its longest edge is at most [maxEdge]; or null. */
    fun decode(
        maxEdge: Int,
        open: () -> InputStream,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return open().use { BitmapFactory.decodeStream(it, null, options) }
    }

    /**
     * The pixel count the image [open] reads declares (a bounds-only read, no pixels allocated); null when it declares
     * no positive size.
     */
    fun declaredPixels(open: () -> InputStream): Long? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return pixels(bounds.outWidth, bounds.outHeight)
    }

    /** [width] x [height] without Int overflow. Pure, so it unit-tests on the JVM. */
    internal fun pixels(
        width: Int,
        height: Int,
    ): Long = width.toLong() * height.toLong()

    /**
     * The power-of-two inSampleSize that brings a [width] x [height] image's longest edge to at most [maxEdge] — the
     * decode's memory bound, whatever dimensions the (untrusted) image declares. Pure, so it unit-tests on the JVM.
     */
    internal fun sampleSize(
        width: Int,
        height: Int,
        maxEdge: Int,
    ): Int {
        var sample = 1
        while (maxOf(width, height) / sample > maxEdge) sample *= 2
        return sample
    }
}
