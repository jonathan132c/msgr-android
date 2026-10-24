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
