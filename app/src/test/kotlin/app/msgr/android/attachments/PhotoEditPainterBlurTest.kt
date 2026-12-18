// Image sizes, rectangles and pixel thresholds are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android.attachments

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
import app.msgr.core.camera.PhotoEdits
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * MSGR-31.9-ANDROID AC1/AC3 on the host, over [PhotoEditPainter] — the ONE pixel path the preview and the send share —
 * with real native pixels (Robolectric's native graphics) and a textured synthetic photo, so the clip's contract is
 * pinned without a device: the pixels inside a blur area change, every pixel OUTSIDE it is exactly what the photo had
 * (also under a turn and a crop, where the area moves), and ink drawn over the area stays crisp.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class PhotoEditPainterBlurTest {
    private val area = NormRect(0.25f, 0.25f, 0.5f, 0.6f)

    /** A deterministic noisy photo: every pixel differs from its neighbours, so any blur changes it. */
    private fun photo(
        w: Int = 160,
        h: Int = 120,
    ): Bitmap {
        var seed = 12345
        val pixels =
            IntArray(w * h) {
                seed = seed * 1103515245 + 12345
                Color.rgb((seed ushr 16) and 0xFF, (seed ushr 8) and 0xFF, seed and 0xFF)
            }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun render(
        source: Bitmap,
        edits: PhotoEdits,
        patches: BlurPatches = BlurPatches(),
    ): Bitmap {
        val plan = FlattenPlan.of(source.width, source.height, edits)
        val out = Bitmap.createBitmap(plan.outputW, plan.outputH, Bitmap.Config.ARGB_8888)
        PhotoEditPainter.paint(Canvas(out), source, edits, plan.outputW, plan.outputH, Typeface.DEFAULT, patches)
        return out
    }

    /** The area's output pixels under [plan] (the clip's rectangle, in the flattened image). */
    private fun outputArea(
        plan: FlattenPlan,
        rect: NormRect,
    ): android.graphics.Rect {
        val a = plan.toOutput(NormPoint(rect.left, rect.top))
        val b = plan.toOutput(NormPoint(rect.right, rect.bottom))
        return android.graphics.Rect(
            minOf(a.x, b.x).roundToInt(),
            minOf(a.y, b.y).roundToInt(),
            maxOf(a.x, b.x).roundToInt(),
            maxOf(a.y, b.y).roundToInt(),
        )
    }

    private fun unequalOutside(
        a: Bitmap,
        b: Bitmap,
        inside: android.graphics.Rect,
    ): Int {
        var unequal = 0
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                if (!inside.contains(x, y) && a.getPixel(x, y) != b.getPixel(x, y)) unequal++
            }
        }
        return unequal
    }

    private fun changedInside(
        a: Bitmap,
        b: Bitmap,
        inside: android.graphics.Rect,
    ): Double {
        var changed = 0
        for (y in inside.top until inside.bottom) {
            for (x in inside.left until inside.right) if (a.getPixel(x, y) != b.getPixel(x, y)) changed++
        }
        return changed.toDouble() / (inside.width() * inside.height())
    }

    @Test
    fun `an area changes its own pixels and not one pixel outside it`() {
        val source = photo()
        val blurred = render(source, PhotoEdits.None.withBlurs(listOf(area)))
        val plain = render(source, PhotoEdits.None)
        val inside = outputArea(FlattenPlan.of(source.width, source.height, PhotoEdits.None), area)

        val changed = changedInside(plain, blurred, inside)
        assertTrue("most of the area is altered: $changed", changed > 0.9)
        assertEquals("pixels outside the area that are not exactly equal", 0, unequalOutside(plain, blurred, inside))
    }

    @Test
    fun `two areas leave everything but the two exactly equal`() {
        val source = photo()
        val second = NormRect(0.6f, 0.1f, 0.9f, 0.4f)
        val blurred = render(source, PhotoEdits.None.withBlurs(listOf(area, second)))
        val plain = render(source, PhotoEdits.None)
        val plan = FlattenPlan.of(source.width, source.height, PhotoEdits.None)
        val a = outputArea(plan, area)
        val b = outputArea(plan, second)

        val changedA = changedInside(plain, blurred, a)
        val changedB = changedInside(plain, blurred, b)
        assertTrue("both areas are altered: $changedA, $changedB", changedA > 0.9 && changedB > 0.9)
        var unequal = 0
        for (y in 0 until plain.height) {
            for (x in 0 until plain.width) {
                if (!a.contains(x, y) && !b.contains(x, y) && plain.getPixel(x, y) != blurred.getPixel(x, y)) unequal++
            }
        }
        assertEquals("pixels outside both areas that are not exactly equal", 0, unequal)
    }

    @Test
    fun `under a quarter turn and a crop the area moves with the face and the outside is still untouched`() {
        val source = photo()
        val base = PhotoEdits.None.rotated().withCrop(CropRatio.Square)
        val edits = PhotoEdits(base.entries + EditEntry.Blur(1L, area, detected = true))
        val plan = FlattenPlan.of(source.width, source.height, edits)
        val inside = outputArea(plan, area)

        val blurred = render(source, edits)
        val plain = render(source, base)

        assertEquals("both render at the crop's size", plain.width to plain.height, blurred.width to blurred.height)
        val changed = changedInside(plain, blurred, inside)
        assertTrue("the turned area is altered: $changed", changed > 0.9)
        val unequal = unequalOutside(plain, blurred, inside)
        assertEquals("pixels outside the turned area that are not exactly equal", 0, unequal)
    }

    @Test
    fun `a stroke drawn over an area stays crisp and a flat area stays flat`() {
        val source = photo()
        val middle = NormPoint(0.375f, 0.425f)
        val stroke = EditEntry.Stroke(listOf(middle, NormPoint(0.45f, 0.45f)), PenWidth.Thick, PenColour.White)
        val withInk = PhotoEdits.None.withBlurs(listOf(area)).withStroke(stroke)
        val plan = FlattenPlan.of(source.width, source.height, withInk)
        val at = plan.toOutput(middle)

        val blurred = render(source, withInk)
        val inkOnly = render(source, PhotoEdits.None.withStroke(stroke))

        val x = at.x.roundToInt()
        val y = at.y.roundToInt()
        val message = "the stroke's centre pixel is the same with and without the blur"
        assertEquals(message, inkOnly.getPixel(x, y), blurred.getPixel(x, y))

        val colour = Color.rgb(40, 90, 200)
        val flat = Bitmap.createBitmap(IntArray(160 * 120) { colour }, 160, 120, Bitmap.Config.ARGB_8888)
        val flatBlurred = render(flat, PhotoEdits.None.withBlurs(listOf(area)))
        val gap = abs(flatBlurred.getPixel(60, 40) - flat.getPixel(60, 40))
        assertEquals("a flat colour is the same colour after the blur", 0, gap)
    }

    @Test
    fun `the cache hands the same blurred patch for the same photo and area and a new one for another`() {
        val source = photo()
        val patches = BlurPatches()

        val first = checkNotNull(patches.patch(source, area))
        val again = patches.patch(source, area)
        val other = patches.patch(source, NormRect(0.6f, 0.1f, 0.9f, 0.4f))

        assertSame("the same area of the same photo is cut once", first, again)
        assertTrue("another area is another patch", first !== other)
        assertEquals("the patch is the area widened by the blur's reach", true, first.source.contains(first.area))
    }

    @Test
    fun `a preview's cache never cuts inside a draw, and draws an area once prepare has cut it`() {
        val source = photo()
        val patches = BlurPatches(cutOnDraw = false)
        val edits = PhotoEdits.None.withBlurs(listOf(area))
        val inside = outputArea(FlattenPlan.of(source.width, source.height, PhotoEdits.None), area)
        val plain = render(source, PhotoEdits.None)

        val unprepared = render(source, edits, patches)
        assertEquals("a draw before prepare cut nothing: ${patches.size}", 0, patches.size)
        assertEquals("an area not cut yet draws as the photo", 0.0, changedInside(plain, unprepared, inside), 0.0)

        runBlocking { patches.prepare(source, listOf(area)) }
        val prepared = render(source, edits, patches)

        assertEquals("prepare cut the one area", 1, patches.size)
        val changed = changedInside(plain, prepared, inside)
        assertTrue("the prepared area is blurred: $changed", changed > 0.9)
    }

    @Test
    fun `prepare drops the patches of removed areas and release empties the cache`() {
        val source = photo()
        val second = NormRect(0.6f, 0.1f, 0.9f, 0.4f)
        val patches = BlurPatches(cutOnDraw = false)
        runBlocking { patches.prepare(source, listOf(area, second)) }
        val kept = patches.patch(source, second)

        runBlocking { patches.prepare(source, listOf(second)) }

        assertEquals("only the listed area is held", 1, patches.size)
        assertEquals("the removed area is gone", null, patches.patch(source, area))
        assertSame("the listed area is not cut again", kept, patches.patch(source, second))
        patches.release()
        assertEquals("release empties the cache", 0, patches.size)
        assertTrue("release recycles what it held", checkNotNull(kept).bitmap.isRecycled)
    }

    @Test
    fun `more areas than the base cap are each cut once and no drawn patch is recycled between draws`() {
        val source = photo()
        val patches = BlurPatches()
        val areas = (0 until 20).map { i -> NormRect(i * 0.045f, 0.1f, i * 0.045f + 0.04f, 0.3f) }
        val edits = PhotoEdits.None.withBlurs(areas)

        render(source, edits, patches)
        val first = areas.map { patches.patch(source, it) }
        render(source, edits, patches)
        val second = areas.map { patches.patch(source, it) }

        val recut = areas.indices.filter { first[it] !== second[it] }
        assertEquals("areas cut again on the second draw", emptyList<Int>(), recut)
        val recycled = first.indices.filter { first[it]?.bitmap?.isRecycled != false }
        assertEquals("patches recycled while still cached or drawn", emptyList<Int>(), recycled)
    }
}
