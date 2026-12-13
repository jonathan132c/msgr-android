package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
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
        requireFits(original, maxEdge)
        val upright = decodeCapture(original, maxEdge) ?: throw IOException("decode failed")
        try {
            val plan = FlattenPlan.of(upright.width, upright.height, edits)
            val flat = createBitmap(plan.outputW, plan.outputH)
            try {
                PhotoEditPainter.paint(Canvas(flat), upright, edits, plan.outputW, plan.outputH, face)
                return jpeg(flat)
            } finally {
                flat.recycle()
            }
        } finally {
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
