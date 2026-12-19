// Image sizes, rectangles and pixel thresholds are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android.attachments

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import app.msgr.android.BuildConfig
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PhotoEdits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/**
 * MSGR-11.278-ANDROID nit 1 on the host: the send's flatten ([CaptureEditFlattener.renderBitmap]) holds at most ONE
 * blur patch at a time (it cuts, draws and recycles each area in turn), where it used to keep every area's patch
 * alive until the whole flatten was done, so its peak above the two bitmaps was the SUM of the patches. Real native
 * pixels (Robolectric's native graphics) over a noisy JPEG built in the test; the peak is read through the debug-only
 * [BlurPatchesProbe] when the flatten releases its patches (assume-skipped in the release unit run, where it is off).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class CaptureEditFlattenerBlurPeakTest {
    private val areas =
        listOf(
            NormRect(0.05f, 0.05f, 0.25f, 0.30f),
            NormRect(0.30f, 0.05f, 0.50f, 0.30f),
            NormRect(0.55f, 0.05f, 0.75f, 0.30f),
            NormRect(0.05f, 0.50f, 0.25f, 0.80f),
        )
    private val edits = PhotoEdits.None.withBlurs(areas)

    /** A noisy 160x120 JPEG: every pixel differs from its neighbours, so any blur changes it. */
    private fun jpeg(): ByteArray {
        var seed = 12345
        val pixels =
            IntArray(160 * 120) {
                seed = seed * 1103515245 + 12345
                Color.rgb((seed ushr 16) and 0xFF, (seed ushr 8) and 0xFF, seed and 0xFF)
            }
        val photo = Bitmap.createBitmap(pixels, 160, 120, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        assertTrue("the test photo encodes", photo.compress(Bitmap.CompressFormat.JPEG, 100, out))
        return out.toByteArray()
    }

    @Test
    fun `the flatten holds at most one blur patch at a time`() {
        assumeTrue("the probe is debug-only", BuildConfig.DEBUG)
        val bytes = jpeg()
        val reference = checkNotNull(decodeCapture(bytes, MAX_EDGE))
        val sizes = areas.map { checkNotNull(BlurPatches().patch(reference, it)).bitmap.allocationByteCount }
        var peak: Pair<Int, Long>? = null
        BlurPatchesProbe.onRelease = { held, heldBytes -> peak = held to heldBytes }
        try {
            CaptureEditFlattener.renderBitmap(bytes, edits, MAX_EDGE, Typeface.DEFAULT).recycle()
        } finally {
            BlurPatchesProbe.onRelease = null
        }

        val seen = checkNotNull(peak) { "the flatten released its patches through the probe" }
        assertEquals("patches alive at once for ${areas.size} areas", 1, seen.first)
        assertEquals("bytes alive at once: the largest single patch, not the sum", sizes.max().toLong(), seen.second)
        assertTrue("the sum would have been larger: ${sizes.sum()}", sizes.sum() > seen.second)
    }

    @Test
    fun `a one-at-a-time flatten paints the same pixels as the cached painter`() {
        val bytes = jpeg()
        val flat = CaptureEditFlattener.renderBitmap(bytes, edits, MAX_EDGE, Typeface.DEFAULT)
        val upright = checkNotNull(decodeCapture(bytes, MAX_EDGE))
        val plan = FlattenPlan.of(upright.width, upright.height, edits)
        val kept = Bitmap.createBitmap(plan.outputW, plan.outputH, Bitmap.Config.ARGB_8888)
        val face = Typeface.DEFAULT
        PhotoEditPainter.paint(Canvas(kept), upright, edits, plan.outputW, plan.outputH, face, BlurPatches())

        assertEquals("same size", kept.width to kept.height, flat.width to flat.height)
        val differing =
            (0 until kept.height).sumOf { y ->
                (0 until kept.width).count { x -> kept.getPixel(x, y) != flat.getPixel(x, y) }
            }
        assertEquals("pixels that differ from the keeping painter's", 0, differing)
    }

    private companion object {
        const val MAX_EDGE = 2048
    }
}
