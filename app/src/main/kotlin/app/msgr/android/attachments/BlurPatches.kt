package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.withClip
import app.msgr.core.camera.BlurRules
import app.msgr.core.camera.BoxBlur
import app.msgr.core.camera.NormRect
import kotlin.math.roundToInt

/**
 * The blurred pixels of Blur faces' areas (MSGR-31.9-ANDROID), cut from the UPRIGHT photo and cached per (bitmap, area)
 * so a Draw drag over a photo that carries blur areas never recomputes a blur. One instance belongs to its caller: the
 * review's preview remembers one per bitmap and the send's flatten makes a fresh one.
 *
 * With [cutOnDraw] (the flatten) a missing patch is cut inside [patch]. Without it (the preview, review round 1) [patch]
 * only reads the cache and answers null for an area not cut yet, so no blur is ever computed inside a draw on the main
 * thread: the preview cuts them off it with [prepare], which also drops the patches of areas no longer listed, and
 * draws each once it is ready. Every cache access holds one lock; the cutting itself runs outside it.
 */
internal class BlurPatches(
    private val cutOnDraw: Boolean = true,
) {
    /** One area's blurred pixels: [bitmap] covers [source] widened by the blur's reach, [area] is what is drawn. */
    class Patch(
        val bitmap: Bitmap,
        val source: Rect,
        val area: Rect,
    ) {
        /**
         * Draws the patch in the SOURCE frame (the caller's matrix) under a hard clip to [area]'s whole pixels. Quarter
         * turns keep that rectangle axis-aligned and the clip is not antialiased, so the pixels outside it are byte for
         * byte what the photo had.
         */
        fun draw(
            canvas: Canvas,
            paint: Paint,
        ) {
            canvas.withClip(area) { drawBitmap(bitmap, source.left.toFloat(), source.top.toFloat(), paint) }
        }
    }

    private data class Key(
        val photo: Bitmap,
        val rect: NormRect,
    )

    /** How many patches are kept: at least [MAX_PATCHES], and every area of the last draw ([fit]). */
    private var capacity = MAX_PATCHES

    private val lock = Any()

    // An evicted patch is dropped, never recycled: the draw that evicted it may already have recorded it into a
    // hardware display list, so its pixels belong to the GC. Only [release] recycles, when no draw uses them.
    private val cache =
        object : LinkedHashMap<Key, Patch>(INITIAL, LOAD, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Patch>): Boolean = size > capacity
        }

    /**
     * Keeps room for [areas] patches, so a draw of that many areas, walked in the same order every pass, finds every
     * one cached instead of each insert evicting the patch needed next. The painter calls it before every draw.
     */
    fun fit(areas: Int) {
        synchronized(lock) { capacity = maxOf(MAX_PATCHES, areas) }
    }

    /**
     * The blurred [rect] of [upright]: the pixels inside it, blurred with the pixels around it as real neighbours. Null
     * only without [cutOnDraw], for an area [prepare] has not cut yet.
     */
    fun patch(
        upright: Bitmap,
        rect: NormRect,
    ): Patch? {
        val key = Key(upright, rect)
        val cached = synchronized(lock) { cache[key] }
        return when {
            cached != null -> cached
            !cutOnDraw -> null
            else -> cut(upright, rect).also { synchronized(lock) { cache[key] = it } }
        }
    }

    /**
     * Cuts every one of [rects] of [upright] not cached yet and drops (never recycles: a draw may have recorded them)
     * the patches of [upright] whose area is no longer in [rects]. Meant for a background thread; it may take a while.
     */
    fun prepare(
        upright: Bitmap,
        rects: List<NormRect>,
    ) {
        val wanted = rects.toSet()
        val missing =
            synchronized(lock) {
                capacity = maxOf(MAX_PATCHES, wanted.size)
                cache.keys.removeAll { it.photo === upright && it.rect !in wanted }
                wanted.filter { Key(upright, it) !in cache }
            }
        missing.forEach { rect ->
            val cut = cut(upright, rect)
            synchronized(lock) { cache[Key(upright, rect)] = cut }
        }
    }

    private fun cut(
        upright: Bitmap,
        rect: NormRect,
    ): Patch {
        val area = pixelArea(upright, rect)
        val radius = BlurRules.radiusPx(area.width(), area.height())
        // The area widened by the radius (inside the photo), so the blur at its edge averages real neighbours.
        val source =
            Rect(
                (area.left - radius).coerceAtLeast(0),
                (area.top - radius).coerceAtLeast(0),
                (area.right + radius).coerceAtMost(upright.width),
                (area.bottom + radius).coerceAtMost(upright.height),
            )
        val pixels = IntArray(source.width() * source.height())
        upright.getPixels(pixels, 0, source.width(), source.left, source.top, source.width(), source.height())
        BoxBlur.blur(pixels, source.width(), source.height(), radius)
        val blurred = Bitmap.createBitmap(pixels, source.width(), source.height(), Bitmap.Config.ARGB_8888)
        return Patch(blurred, source, area)
    }

    /** Recycles every patch. The preview calls it when it leaves the composition; the flatten when it is done. */
    fun release() {
        val patches = synchronized(lock) { cache.values.toList().also { cache.clear() } }
        patches.forEach { it.bitmap.recycle() }
    }

    /** How many patches are held now (tests read it). */
    val size: Int get() = synchronized(lock) { cache.size }

    companion object {
        private const val MAX_PATCHES = 16
        private const val INITIAL = 16
        private const val LOAD = 0.75f

        /** [rect]'s pixels in [upright]: the whole-pixel rectangle, at least 1x1, inside the photo. */
        fun pixelArea(
            upright: Bitmap,
            rect: NormRect,
        ): Rect {
            val w = upright.width
            val h = upright.height
            val left = (rect.left * w).roundToInt().coerceIn(0, w - 1)
            val top = (rect.top * h).roundToInt().coerceIn(0, h - 1)
            val right = (rect.right * w).roundToInt().coerceIn(left + 1, w)
            val bottom = (rect.bottom * h).roundToInt().coerceIn(top + 1, h)
            return Rect(left, top, right, bottom)
        }
    }
}
