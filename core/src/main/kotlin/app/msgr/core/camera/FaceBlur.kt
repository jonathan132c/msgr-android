package app.msgr.core.camera

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The rules of Blur faces (MSGR-31.9-ANDROID), pure JVM so they test without a device: how a detector's pixel boxes and
 * a user's drag become [EditEntry.Blur] rectangles, which area a tap means, and how strongly an area is blurred. The
 * detector itself (ML Kit, on device) lives in :app; it only hands its boxes to [fromDetections].
 */
object BlurRules {
    /** The smallest side, as a fraction of the photo, of a dragged area: a tap-sized wobble adds nothing. */
    const val MIN_FRACTION = 0.03f

    /** The "strongly" rule: the box blur's radius is this fraction of the area's SHORT side. */
    const val STRENGTH = 0.2f

    /** A floor so even a small area is unreadable. */
    const val MIN_RADIUS_PX = 2

    /**
     * The detector's [boxes], in pixels of the upright [srcW] x [srcH] photo, as normalized rectangles in detection
     * order: clamped into the photo (a face at the edge reports a box that runs past it) and with any box nothing is
     * left of dropped.
     */
    fun fromDetections(
        boxes: List<PxRect>,
        srcW: Int,
        srcH: Int,
    ): List<NormRect> {
        if (srcW <= 0 || srcH <= 0) return emptyList()
        return boxes.mapNotNull { box ->
            NormRect.clamped(
                box.left.toFloat() / srcW,
                box.top.toFloat() / srcH,
                box.right.toFloat() / srcW,
                box.bottom.toFloat() / srcH,
            )
        }
    }

    /**
     * The area a drag from [a] to [b] (source-normalized) draws, in either direction and clamped into the photo; null
     * when a side is under [MIN_FRACTION].
     */
    fun fromDrag(
        a: NormPoint,
        b: NormPoint,
    ): NormRect? {
        val rect =
            NormRect.clamped(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)) ?: return null
        return if (rect.right - rect.left < MIN_FRACTION || rect.bottom - rect.top < MIN_FRACTION) null else rect
    }

    /** The id of the LAST-added blur of [edits] that contains [p] (the one drawn on top), or null for a miss. */
    fun hit(
        edits: PhotoEdits,
        p: NormPoint,
    ): Long? = edits.blurs.lastOrNull { contains(it.rect, p) }?.id

    private fun contains(
        rect: NormRect,
        p: NormPoint,
    ): Boolean = p.x in rect.left..rect.right && p.y in rect.top..rect.bottom

    /** The blur radius for an area [rectWpx] x [rectHpx] px: [STRENGTH] of its short side, at least [MIN_RADIUS_PX]. */
    fun radiusPx(
        rectWpx: Int,
        rectHpx: Int,
    ): Int = max(MIN_RADIUS_PX, (STRENGTH * min(rectWpx, rectHpx)).roundToInt())
}

/**
 * A separable box blur on ARGB pixels (MSGR-31.9-ANDROID): [PASSES] box passes in each direction, which approximate a
 * Gaussian, in place. The edge pixel is repeated past the area. Pure JVM; :app wraps a bitmap region around it.
 */
// detekt MagicNumber: the ARGB channel shifts and the window's 2r+1 / half-rounding ARE the algorithm.
@Suppress("MagicNumber")
object BoxBlur {
    const val PASSES = 3

    private const val CHANNELS = 4
    private const val BYTE = 0xFF
    private val SHIFTS = intArrayOf(24, 16, 8, 0)

    /** Blurs [pixels] (row-major, [w] x [h]) by [radius]; a radius of 0 or less leaves them as they are. */
    fun blur(
        pixels: IntArray,
        w: Int,
        h: Int,
        radius: Int,
    ) {
        require(w >= 0 && h >= 0 && pixels.size >= w * h) { "pixel array smaller than $w x $h" }
        if (radius <= 0 || w == 0 || h == 0) return
        val line = IntArray(max(w, h))
        val out = IntArray(max(w, h))
        repeat(PASSES) {
            for (y in 0 until h) {
                System.arraycopy(pixels, y * w, line, 0, w)
                pass(line, out, w, radius)
                System.arraycopy(out, 0, pixels, y * w, w)
            }
            for (x in 0 until w) {
                for (y in 0 until h) line[y] = pixels[y * w + x]
                pass(line, out, h, radius)
                for (y in 0 until h) pixels[y * w + x] = out[y]
            }
        }
    }

    /** One box pass over the first [n] values of [src] into [dst]: each is the rounded mean of its 2r+1 window. */
    private fun pass(
        src: IntArray,
        dst: IntArray,
        n: Int,
        radius: Int,
    ) {
        val window = 2 * radius + 1
        val sums = IntArray(CHANNELS)
        for (k in -radius..radius) add(sums, src[k.coerceIn(0, n - 1)], 1)
        for (i in 0 until n) {
            var packed = 0
            for (c in 0 until CHANNELS) packed = packed or (((sums[c] + window / 2) / window) shl SHIFTS[c])
            dst[i] = packed
            add(sums, src[(i + radius + 1).coerceIn(0, n - 1)], 1)
            add(sums, src[(i - radius).coerceIn(0, n - 1)], -1)
        }
    }

    private fun add(
        sums: IntArray,
        argb: Int,
        sign: Int,
    ) {
        for (c in 0 until CHANNELS) sums[c] += sign * ((argb ushr SHIFTS[c]) and BYTE)
    }
}
