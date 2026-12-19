package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.createBitmap
import app.msgr.android.log.MsgrLogger
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.PhotoEdits
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Flattens a capture's edit list into its pixels (MSGR-31.22-ANDROID): the ONE flatten path, run exactly once when
 * Send is tapped, BEFORE the metadata strip and the encryption. Later edit tools add entries to the list and are drawn
 * by [PhotoEditPainter]; none may bypass this. The result is an in-memory JPEG, never a file (the plaintext invariant);
 * [CaptureMediaStripper.stripPhoto] then re-encodes it metadata-free.
 */
internal object CaptureEditFlattener {
    /** JPEG quality of the intermediate: the strip re-encodes at 85, so this only avoids a second lossy step here. */
    private const val INTERMEDIATE_QUALITY = 100

    /**
     * [original] with [edits] applied (text drawn in [face]), decoded upright and bounded by [quality]'s edge;
     * [original] itself, untouched
     * and undecoded, when [edits] is empty. Throws [IOException] when the photo is not an image or does not fit in
     * memory at the edit's size. Blocking: off the main thread.
     */
    fun flatten(
        original: ByteArray,
        edits: PhotoEdits,
        quality: CaptureQuality,
        face: Typeface,
    ): ByteArray {
        if (edits.isEmpty) return original
        return try {
            render(original, edits, CaptureMediaStripper.photoEdge(quality), face)
        } catch (e: OutOfMemoryError) {
            MsgrLogger.error(LOG_TAG, "capture_flatten_failed", e)
            throw IOException("photo too large to edit", e)
        }
    }

    private fun render(
        original: ByteArray,
        edits: PhotoEdits,
        maxEdge: Int,
        face: Typeface,
    ): ByteArray {
        val flat = renderBitmap(original, edits, maxEdge, face)
        try {
            return jpeg(flat)
        } finally {
            flat.recycle()
        }
    }

    /**
     * The flattened pixels BEFORE the JPEG: [original] decoded upright (bounded by [maxEdge]) and painted under
     * [edits], blur areas included (MSGR-31.9-ANDROID). The JPEG path above is the only production caller; it is split
     * out so a test reads the exact pixels (JPEG blocking would bleed across a blur area's edge). The caller recycles
     * the result.
     *
     * MSGR-11.278-ANDROID: the patches are not kept ([BlurPatches] `keep = false`): each blur area is cut, drawn on
     * this software Canvas and recycled in turn, so the peak is the upright photo + the output + ONE patch (and that
     * patch's transient pixel array), not the sum of every area's patch. One area covering most of an original-size
     * frame is still one bitmap more; an [OutOfMemoryError] there is still an [IOException] ([flatten]).
     */
    @VisibleForTesting
    internal fun renderBitmap(
        original: ByteArray,
        edits: PhotoEdits,
        maxEdge: Int,
        face: Typeface,
    ): Bitmap {
        requireFits(original, maxEdge)
        val upright = decodeCapture(original, maxEdge) ?: throw IOException("decode failed")
        val patches = BlurPatches(keep = false)
        try {
            val plan = FlattenPlan.of(upright.width, upright.height, edits)
            val flat = createBitmap(plan.outputW, plan.outputH)
            PhotoEditPainter.paint(Canvas(flat), upright, edits, plan.outputW, plan.outputH, face, patches)
            return flat
        } finally {
            patches.release()
            upright.recycle()
        }
    }

    /** HD has no edge bound, so a photo declaring more than an original-size decode may hold is refused first. */
    private fun requireFits(
        original: ByteArray,
        maxEdge: Int,
    ) {
        if (maxEdge != ImageSanitizer.ORIGINAL_EDGE) return
        val declared = AttachmentBitmaps.declaredPixels { ByteArrayInputStream(original) }
        if (declared == null || !ImageSanitizer.fitsOriginal(declared)) throw IOException("photo too large to edit")
    }

    private fun jpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, INTERMEDIATE_QUALITY, out)) {
            throw IOException("JPEG encode failed")
        }
        return out.toByteArray()
    }

    private const val LOG_TAG = "msgr.camera"
}
