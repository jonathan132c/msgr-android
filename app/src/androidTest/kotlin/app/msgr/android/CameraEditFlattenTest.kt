// Fixture sizes and normalized points are literal test geometry, not application design values.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureEditFlattener
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.PhotoEditPainter
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
import app.msgr.core.camera.PhotoEdits
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/**
 * (MSGR-31.23-ANDROID adds the display-font text case.) MSGR-31.22-ANDROID AC1 and AC5 on real pixels (the supplementary proof; the declared one is the :core unit tests):
 * [CaptureEditFlattener] over a JPEG of four solid quadrants. A Square crop plus one turn is a square image whose
 * quadrants moved one place clockwise; each preset and a free rectangle have their size and shape; four turns restore
 * the orientation; every pen colour and width draws its own colour; the result carries no EXIF. Empty edits hand back
 * the very same bytes, never decoded.
 */
@RunWith(AndroidJUnit4::class)
class CameraEditFlattenTest {
    private val scratch = File(targetContext().cacheDir, "camera-edit-flatten").also { it.mkdirs() }
    private val quad = CameraSendFixtures.QUADRANTS

    @After
    fun clean() {
        scratch.deleteRecursively()
    }

    private fun photo(
        width: Int = 400,
        height: Int = 300,
    ) = CameraSendFixtures.quadrantJpeg(scratch, width, height)

    private fun flatten(
        bytes: ByteArray,
        edits: PhotoEdits,
    ) = CaptureEditFlattener.flatten(bytes, edits, CaptureQuality.Standard, EditTextFace.display(targetContext()))

    private fun render(
        upright: Bitmap,
        edits: PhotoEdits,
        face: Typeface,
    ): Bitmap {
        val out = createBitmap(upright.width, upright.height)
        PhotoEditPainter.paint(Canvas(out), upright, edits, upright.width, upright.height, face)
        return out
    }

    private fun differingPixels(
        a: Bitmap,
        b: Bitmap,
    ): Int = (0 until a.height).sumOf { y -> (0 until a.width).count { x -> a.getPixel(x, y) != b.getPixel(x, y) } }

    @Test
    fun aTextItemIsDrawnInTheDisplayFaceNotASystemOne() {
        // MSGR-31.23-ANDROID: one text item through the shared painter, in Bricolage 700 versus the system's bold.
        val upright = decodePhoto(photo(800, 600))
        val edits = PhotoEdits.None.withText(EditEntry.Text(1L, "MM", NormPoint(0.5f, 0.5f), 2f))
        val context = targetContext()

        val display = render(upright, edits, EditTextFace.display(context))
        val direct = render(upright, edits, checkNotNull(ResourcesCompat.getFont(context, R.font.bricolage_grotesque_bold)))
        val system = render(upright, edits, Typeface.DEFAULT_BOLD)
        val plain = render(upright, PhotoEdits.None, Typeface.DEFAULT_BOLD)

        assertEquals("the display face is the bundled Bricolage file", 0, differingPixels(display, direct))
        assertTrue("the display face differs from the system face", differingPixels(display, system) > 0)
        assertTrue("text changed pixels at all", differingPixels(display, plain) > 0)
        val plan = FlattenPlan.of(upright.width, upright.height, edits)
        val box = PhotoEditPainter.textBounds(edits.texts.single(), plan, 600f, EditTextFace.display(context))
        val inside = (box.top.toInt()..box.bottom.toInt()).flatMap { y ->
            (box.left.toInt()..box.right.toInt()).map { x -> display.getPixel(x, y) }
        }
        assertTrue("some pixel inside the box is the text ink", inside.any { it == CameraSendDimens.textInk.toArgb() })
        assertEquals("a pixel far outside the box is untouched", plain.getPixel(5, 5), display.getPixel(5, 5))
    }

    @Test
    fun emptyEditsAreTheOriginalBytesUntouched() {
        val original = photo()

        assertSame("the empty list's flatten", original, flatten(original, PhotoEdits.None))
    }

    @Test
    fun squareAndOneTurnIsSquareAndEachQuadrantMovedOnePlaceClockwise() {
        val flat = flatten(photo(), PhotoEdits.None.withCrop(CropRatio.Square).rotated())

        val size = photoSize(flat)
        assertEquals("square and rotated: the shorter edge, a square", 300 to 300, size)
        val (topLeft, topRight, bottomLeft, bottomRight) = quadrantCentres(decodePhoto(flat))
        // Stored: red green / blue yellow. One quarter turn clockwise: blue red / yellow green.
        assertNearColour("top-left is the stored bottom-left", quad[2], topLeft, QUADRANT_TOLERANCE)
        assertNearColour("top-right is the stored top-left", quad[0], topRight, QUADRANT_TOLERANCE)
        assertNearColour("bottom-left is the stored bottom-right", quad[3], bottomLeft, QUADRANT_TOLERANCE)
        assertNearColour("bottom-right is the stored top-right", quad[1], bottomRight, QUADRANT_TOLERANCE)
    }

    @Test
    fun fourTurnsRestoreTheOriginalOrientation() {
        val turned = PhotoEdits.None.rotated().rotated().rotated().rotated()

        val flat = flatten(photo(), turned)

        assertEquals("size after four turns", 400 to 300, photoSize(flat))
        quadrantCentres(decodePhoto(flat)).forEachIndexed { i, pixel ->
            assertNearColour("quadrant $i after four turns", quad[i], pixel, QUADRANT_TOLERANCE)
        }
    }

    @Test
    fun eachPresetAndAFreeRectangleHaveTheirSizeAndShape() {
        val bytes = photo(400, 300)
        listOf(CropRatio.Original, CropRatio.Square, CropRatio.FourThree, CropRatio.SixteenNine).forEach { ratio ->
            val expected = FlattenPlan.of(400, 300, PhotoEdits.None.withCrop(ratio))

            val size = photoSize(flatten(bytes, PhotoEdits.None.withCrop(ratio)))

            assertEquals("$ratio: the flattened size is the plan's", expected.outputW to expected.outputH, size)
        }
        assertEquals("Original keeps the photo's own size", 400 to 300, photoSize(flatten(bytes, PhotoEdits.None.withCrop(CropRatio.Original).rotated().rotated())))
        assertEquals("Square", 300 to 300, photoSize(flatten(bytes, PhotoEdits.None.withCrop(CropRatio.Square))))
        assertEquals("16:9", 400 to 225, photoSize(flatten(bytes, PhotoEdits.None.withCrop(CropRatio.SixteenNine))))
        val free = PhotoEdits.None.withCrop(CropRatio.Free, NormRect(0.5f, 0f, 1f, 0.5f))
        val freeFlat = flatten(bytes, free)
        assertEquals("a free rectangle is its pixels", 200 to 150, photoSize(freeFlat))
        assertNearColour("the free rectangle holds only the top-right quadrant", quad[1], decodePhoto(freeFlat).getPixel(100, 75), QUADRANT_TOLERANCE)
    }

    private fun line(
        y: Float,
        width: PenWidth,
        colour: PenColour,
    ) = EditEntry.Stroke(listOf(NormPoint(0.1f, y), NormPoint(0.4f, y)), width, colour)

    @Test
    fun everyPenColourIsDrawnInItsOwnColour() {
        var edits = PhotoEdits.None
        PenColour.entries.forEachIndexed { i, colour -> edits = edits.withStroke(line(0.08f + 0.08f * i, PenWidth.Thick, colour)) }

        val flat = decodePhoto(flatten(photo(800, 600), edits))

        PenColour.entries.forEachIndexed { i, colour ->
            val y = ((0.08f + 0.08f * i) * flat.height).toInt()
            assertNearColour("$colour stroke", CameraSendDimens.pen(colour).toArgb(), flat.getPixel((0.25f * flat.width).toInt(), y), STROKE_TOLERANCE)
        }
    }

    @Test
    fun theThreePenWidthsDrawThickerAndThickerLines() {
        val widths = PenWidth.entries
        var edits = PhotoEdits.None
        widths.forEachIndexed { i, width -> edits = edits.withStroke(line(0.1f + 0.12f * i, width, PenColour.White)) }

        // 2000x1500: the pens are 6, 12 and 24 px of the 1500 px short edge, wide enough to survive JPEG's chroma blur.
        val flat = decodePhoto(flatten(photo(2000, 1500), edits))

        val thickness =
            widths.mapIndexed { i, _ ->
                val x = (0.25f * flat.width).toInt()
                val centre = ((0.1f + 0.12f * i) * flat.height).toInt()
                (centre - 60..centre + 60).count { y -> flat.getPixel(x, y).let { Color.red(it) > 150 && Color.green(it) > 150 && Color.blue(it) > 150 } }
            }
        assertTrue("line thickness in px, thin to thick: $thickness", thickness[0] in 1 until thickness[1] && thickness[1] < thickness[2])
    }

    @Test
    fun aStrokeStaysOnItsContentWhenTheCropAndTurnComeAfterIt() {
        val bytes = photo(400, 300)
        // A red mark at the stored top-left quadrant's centre (a tiny stroke), then a turn: it moves with the photo.
        val mark = EditEntry.Stroke(listOf(NormPoint(0.25f, 0.25f), NormPoint(0.251f, 0.25f)), PenWidth.Thick, PenColour.White)
        val flat = decodePhoto(flatten(bytes, PhotoEdits.None.withStroke(mark).rotated()))

        // After one turn the stored top-left is the top-right: the white mark is at (0.75, 0.25) of the rotated image.
        assertNearColour("the mark followed its content", CameraSendDimens.penWhite.toArgb(), flat.getPixel(flat.width * 3 / 4, flat.height / 4), STROKE_TOLERANCE)
        assertFarFromColour("nothing at the old place", CameraSendDimens.penWhite.toArgb(), flat.getPixel(flat.width / 4, flat.height / 4), 40)
    }

    @Test
    fun theFlattenedPhotoCarriesNoMetadata() {
        val tagged = CameraSendFixtures.quadrantJpeg(scratch, 400, 300, orientation = ExifInterface.ORIENTATION_ROTATE_90, tagged = true)
        assertTrue("the fixture has GPS", ExifInterface(ByteArrayInputStream(tagged)).latLong != null)

        val flat = flatten(tagged, PhotoEdits.None.rotated())

        val exif = ExifInterface(ByteArrayInputStream(flat))
        assertNull("a location in the flattened photo", exif.latLong)
        assertNull("the device in the flattened photo", exif.getAttribute(ExifInterface.TAG_MAKE))
    }
}
