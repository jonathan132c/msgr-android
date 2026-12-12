// Colour masks and pixel fractions are literal geometry, not application design values.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.assertTrue
import kotlin.math.abs

/** MSGR-31.22-ANDROID: reading a flattened or delivered JPEG back, shared by the edit suites' pixel proofs. */

/** [jpeg] decoded as it is (no EXIF turn: a flattened or delivered photo carries none). */
internal fun decodePhoto(jpeg: ByteArray): Bitmap = checkNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)) {
    "the bytes are not a decodable image"
}

/** The pixel size of [jpeg] read from its header only. */
internal fun photoSize(jpeg: ByteArray): Pair<Int, Int> {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    return bounds.outWidth to bounds.outHeight
}

/** Asserts [actual]'s red, green and blue are each within [tolerance] of [expected]'s, naming [what] and both. */
internal fun assertNearColour(
    what: String,
    expected: Int,
    actual: Int,
    tolerance: Int,
) {
    val deltas = listOf(Color.red(expected) - Color.red(actual), Color.green(expected) - Color.green(actual), Color.blue(expected) - Color.blue(actual))
    assertTrue(
        "$what: expected #${"%06X".format(expected and 0xFFFFFF)} within $tolerance, was #${"%06X".format(actual and 0xFFFFFF)}",
        deltas.all { abs(it) <= tolerance },
    )
}

/** Asserts [actual] is NOT within [tolerance] of [unexpected] on at least one channel. */
internal fun assertFarFromColour(
    what: String,
    unexpected: Int,
    actual: Int,
    tolerance: Int,
) {
    val deltas = listOf(Color.red(unexpected) - Color.red(actual), Color.green(unexpected) - Color.green(actual), Color.blue(unexpected) - Color.blue(actual))
    assertTrue("$what: #${"%06X".format(actual and 0xFFFFFF)} is within $tolerance of #${"%06X".format(unexpected and 0xFFFFFF)}", deltas.any { abs(it) > tolerance })
}

/** The four quadrant centres of [bitmap]: top-left, top-right, bottom-left, bottom-right. */
internal fun quadrantCentres(bitmap: Bitmap): List<Int> {
    val w = bitmap.width
    val h = bitmap.height
    return listOf(
        bitmap.getPixel(w / 4, h / 4),
        bitmap.getPixel(w * 3 / 4, h / 4),
        bitmap.getPixel(w / 4, h * 3 / 4),
        bitmap.getPixel(w * 3 / 4, h * 3 / 4),
    )
}

/** JPEG's per-channel drift on a solid fill: far larger than needed, far smaller than the gap between the quadrants. */
internal const val QUADRANT_TOLERANCE = 14

/** A thin stroke's centre pixel drifts more (chroma subsampling around it). */
internal const val STROKE_TOLERANCE = 28
