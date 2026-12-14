// The output size, positions and tolerances are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.PhotoEditPainter
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.camera.TextSizing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-31.23-ANDROID review nit: the longest text at the largest pinch is drawn small enough that its one line fits the
 * output's width (so it can be dragged fully onto the photo), and a short text keeps its size.
 */
@RunWith(AndroidJUnit4::class)
class PhotoEditTextFitTest {
    private val face = EditTextFace.display(targetContext())

    private fun bounds(entry: EditEntry.Text): android.graphics.RectF {
        val edits = PhotoEdits.None.withText(entry)
        val plan = FlattenPlan.of(OUT_W, OUT_H, edits)
        return PhotoEditPainter.textBounds(entry, plan, minOf(OUT_W, OUT_H).toFloat(), face)
    }

    @Test
    fun theLongestTextAtTheLargestScaleFitsTheWidth() {
        val longest = "W".repeat(TextSizing.MAX_TEXT_CHARS)
        val box = bounds(EditEntry.Text(1L, longest, NormPoint(0.5f, 0.5f), TextSizing.MAX_SCALE))

        val room = OUT_W * TextSizing.MAX_WIDTH_FRACTION + 1f
        assertTrue("the line is ${box.width()} px wide on a $OUT_W px photo", box.width() <= room)
        assertTrue("left edge on the photo: $box", box.left >= 0f)
        assertTrue("right edge on the photo: $box", box.right <= OUT_W.toFloat())
    }

    @Test
    fun aShortTextKeepsItsSize() {
        val box = bounds(EditEntry.Text(1L, "Hi", NormPoint(0.5f, 0.5f), 1f))

        val glyph = TextSizing.BASE_FRACTION * minOf(OUT_W, OUT_H)
        assertEquals("unshrunk glyph box height ~ the text size", 1f, box.height() / glyph, 0.5f)
    }

    private companion object {
        const val OUT_W = 900
        const val OUT_H = 1200
    }
}
