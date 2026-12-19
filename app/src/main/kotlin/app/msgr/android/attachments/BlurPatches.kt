package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.withClip
import app.msgr.android.BuildConfig
import app.msgr.core.camera.BlurRules
import app.msgr.core.camera.BoxBlur
import app.msgr.core.camera.NormRect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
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
 *
 * Without [keep] (the flatten, MSGR-11.278-ANDROID) [drawArea] cuts, draws and recycles ONE patch at a time and caches
 * nothing, so the flatten's peak is the upright photo, the output and a single patch, never the sum of every area's
 * patch. [keep] false needs [cutOnDraw]: nothing else would ever cut. [onCut] is a test seam (production never passes
 * it): called after each cut and before its patch is stored or drawn.
 */
internal class BlurPatches(
    private val cutOnDraw: Boolean = true,
    private val keep: Boolean = true,
    private val onCut: (NormRect) -> Unit = {},
) {
    init {
        require(cutOnDraw || keep) { "a cache that keeps nothing must cut on draw" }
    }

    /** One area's blurred pixels: [bitmap] covers [source] widened by the blur's reach, [area] is what is drawn. */
    class Patch(
        val bitmap: Bitmap,
        val source: Rect,
        val area: Rect,
    ) {
        /** The bitmap's bytes, read once: a recycled bitmap answers 0, but the accounting subtracts what it added. */
        internal val bytes: Long = bitmap.allocationByteCount.toLong()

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

    // Bumped under [lock] by every [prepare] and by [release]: a prepare whose number is no longer current has been
    // superseded and stores nothing (MSGR-11.278-ANDROID).
    private var generation = 0L

    // What this instance holds: the patches in the cache plus one being cut or drawn. All under [lock].
    private var held = 0
    private var heldBytes = 0L
    private var peakHeld = 0
    private var peakHeldBytes = 0L

    // An evicted patch is dropped, never recycled: the draw that evicted it may already have recorded it into a
    // hardware display list, so its pixels belong to the GC. Only [release] recycles, when no draw uses them.
    private val cache =
        object : LinkedHashMap<Key, Patch>(INITIAL, LOAD, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Patch>): Boolean {
                val evict = size > capacity
                if (evict) unhold(eldest.value)
                return evict
            }
        }

    /** Counts [patch] as held. The caller holds [lock]. */
    private fun hold(patch: Patch) {
        held++
        heldBytes += patch.bytes
        peakHeld = maxOf(peakHeld, held)
        peakHeldBytes = maxOf(peakHeldBytes, heldBytes)
    }

    /** Counts [patch] as no longer held. The caller holds [lock]. */
    private fun unhold(patch: Patch) {
        held--
        heldBytes -= patch.bytes
    }

    /** Puts [patch] in the cache under [key]; one it replaces is no longer held. The caller holds [lock]. */
    private fun store(
        key: Key,
        patch: Patch,
    ) {
        cache.put(key, patch)?.let { unhold(it) }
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
            else -> cut(upright, rect).also { synchronized(lock) { store(key, it) } }
        }
    }

    /**
     * Draws [rect]'s blurred patch of [upright] into [canvas] as [Patch.draw] does. With [keep] that is [patch] and its
     * cache. Without it the patch is cut, drawn and recycled here and never cached, so only one is alive at a time.
     *
     * The recycle is safe ONLY on a SOFTWARE bitmap Canvas, which rasterises at drawBitmap: the flatten's Canvas(flat).
     * The preview's hardware display list reads a patch long after the draw call returns, so it never goes without
     * [keep]: evicted patches there are dropped, never recycled (see [cache]).
     */
    fun drawArea(
        canvas: Canvas,
        paint: Paint,
        upright: Bitmap,
        rect: NormRect,
    ) {
        if (keep) {
            patch(upright, rect)?.draw(canvas, paint)
            return
        }
        val patch = cut(upright, rect)
        try {
            patch.draw(canvas, paint)
        } finally {
            patch.bitmap.recycle()
            synchronized(lock) { unhold(patch) }
        }
    }

    /**
     * Cuts every one of [rects] of [upright] not cached yet and drops (never recycles: a draw may have recorded them)
     * the patches of [upright] whose area is no longer in [rects]. Meant for a background thread; it may take a while.
     *
     * MSGR-11.278-ANDROID: a prepare stops when its coroutine is cancelled or a newer [prepare] or [release] has taken
     * over (its generation is no longer current), before each cut and again before each store, so a superseded prepare
     * starts no further cut and never puts back a patch the newer one dropped. A cut that is not stored was never
     * cached or drawn, so it is recycled at once.
     *
     * Accepted residual (review round 1): the check is per rect, not inside a cut. A cut already started (its
     * IntArray, getPixels, [BoxBlur.blur] and createBitmap) runs to its end before the prepare notices, so a one-area
     * prepare superseded mid-cut still pays for that one blur, and on the multi-threaded work dispatcher it may
     * overlap the newer prepare's cut, briefly holding two patches. Interrupting the blur passes would need a
     * cancellation hook in :core's BoxBlur, which the send's flatten shares; the bound is one area's patch per
     * superseded prepare.
     */
    suspend fun prepare(
        upright: Bitmap,
        rects: List<NormRect>,
    ) {
        val context = currentCoroutineContext()
        val wanted = rects.toSet()
        val (mine, missing) =
            synchronized(lock) {
                capacity = maxOf(MAX_PATCHES, wanted.size)
                val stale = cache.keys.filter { it.photo === upright && it.rect !in wanted }
                stale.forEach { key -> cache.remove(key)?.let { unhold(it) } }
                ++generation to wanted.filter { Key(upright, it) !in cache }
            }
        for (rect in missing) {
            context.ensureActive()
            if (synchronized(lock) { mine != generation }) return
            val cut = cut(upright, rect)
            val stored =
                synchronized(lock) {
                    val current = mine == generation && context.isActive
                    if (current) store(Key(upright, rect), cut) else unhold(cut)
                    current
                }
            if (!stored) {
                cut.bitmap.recycle()
                context.ensureActive()
                return
            }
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
        return Patch(blurred, source, area).also {
            synchronized(lock) { hold(it) }
            onCut(rect)
        }
    }

    /** Recycles every patch. The preview calls it when it leaves the composition; the flatten when it is done. */
    fun release() {
        val (patches, peak) =
            synchronized(lock) {
                generation++
                val all = cache.values.toList()
                all.forEach { unhold(it) }
                cache.clear()
                all to (peakHeld to peakHeldBytes)
            }
        patches.forEach { it.bitmap.recycle() }
        if (BuildConfig.DEBUG) BlurPatchesProbe.onRelease?.invoke(peak.first, peak.second)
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

/**
 * Debug-only observation of [BlurPatches] (like [app.msgr.android.ui.camera.CameraEditProbe]): [onRelease] gets the
 * most patches and bytes an instance held at once, when it is released. Null in production, never called in release.
 */
internal object BlurPatchesProbe {
    @Volatile
    var onRelease: ((peakHeld: Int, peakHeldBytes: Long) -> Unit)? = null
}
