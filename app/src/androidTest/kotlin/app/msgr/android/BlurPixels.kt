// Pixel geometry, thresholds and sizes of the blur proofs are literal test numbers.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import app.msgr.android.attachments.BlurPatches
import app.msgr.android.attachments.CaptureMediaStripper
import app.msgr.android.attachments.decodeCapture
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.camera.NormRect
import kotlin.math.abs

/** MSGR-31.9-ANDROID: the pixel judgements the blur proofs share (areas, difference, "nothing outside changed"). */
internal object BlurPixels {
    /** A face area must differ from the plain photo by at least this much per channel on average (0..255). */
    const val BLUR_MIN_MEAN = 6.0

    /** ... and at least this share of its pixels must have changed at all. */
    const val BLUR_MIN_CHANGED = 0.9

    /** The mean per-channel gap a second JPEG pass (the strip's q85 over the flatten's q100) may add. */
    const val MEAN_TOLERANCE = 6.0

    /** The standard-quality decode edge the flatten uses. */
    val edge: Int get() = CaptureMediaStripper.photoEdge(CaptureQuality.Standard)

    /** [bytes] decoded upright the way the review and the flatten decode a capture. */
    fun upright(bytes: ByteArray): Bitmap = checkNotNull(decodeCapture(bytes, edge)) { "the fixture did not decode" }

    /** [rect]'s whole pixels in [photo] (the flatten's own rounding), shrunk by [inset] on every side. */
    fun area(
        photo: Bitmap,
        rect: NormRect,
        inset: Int = 0,
    ): Rect = BlurPatches.pixelArea(photo, rect).also { it.inset(inset, inset) }

    /** The mean per-channel absolute difference of [a] and [b] over [region] (same size photos). */
    fun meanDifference(
        a: Bitmap,
        b: Bitmap,
        region: Rect = Rect(0, 0, a.width, a.height),
    ): Double {
        var total = 0L
        eachPixel(region) { x, y -> total += channelGap(a.getPixel(x, y), b.getPixel(x, y)) }
        return total.toDouble() / (region.width().toLong() * region.height() * 3)
    }

    /** The share of [region]'s pixels that differ at all between [a] and [b]. */
    fun changedFraction(
        a: Bitmap,
        b: Bitmap,
        region: Rect,
    ): Double {
        var changed = 0L
        eachPixel(region) { x, y -> if (a.getPixel(x, y) != b.getPixel(x, y)) changed++ }
        return changed.toDouble() / (region.width().toLong() * region.height())
    }

    /** How many pixels outside every [areas] (each widened by [outset]) differ between [a] and [b]: 0 = untouched. */
    fun unequalOutside(
        a: Bitmap,
        b: Bitmap,
        areas: List<Rect>,
        outset: Int = 1,
    ): Int {
        val wide = areas.map { Rect(it).apply { inset(-outset, -outset) } }
        var unequal = 0
        eachPixel(Rect(0, 0, a.width, a.height)) { x, y ->
            if (wide.none { it.contains(x, y) } && a.getPixel(x, y) != b.getPixel(x, y)) unequal++
        }
        return unequal
    }

    /** Intersection over union of two normalized rectangles. */
    fun iou(
        a: NormRect,
        b: NormRect,
    ): Float {
        val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (w <= 0f || h <= 0f) return 0f
        val inter = w * h
        return inter / ((a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - inter)
    }

    private fun channelGap(
        p: Int,
        q: Int,
    ): Int = abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))

    private inline fun eachPixel(
        region: Rect,
        visit: (Int, Int) -> Unit,
    ) {
        for (y in region.top until region.bottom) for (x in region.left until region.right) visit(x, y)
    }
}
