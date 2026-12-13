package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-31.22-ANDROID AC1/AC5: the edit list's own rules (strokes, undo, the crop, the quarter turns). */
class PhotoEditsTest {
    private fun stroke(
        seed: Float,
        width: PenWidth = PenWidth.Medium,
        colour: PenColour = PenColour.White,
    ) = EditEntry.Stroke(listOf(NormPoint(seed, seed), NormPoint(seed + 0.1f, seed + 0.1f)), width, colour)

    @Test
    fun `three strokes and one undo leave the first two`() {
        val first = stroke(0.1f)
        val second = stroke(0.3f)
        val third = stroke(0.5f)
        val edits = PhotoEdits.None.withStroke(first).withStroke(second).withStroke(third).undoStroke()

        assertEquals(2, edits.strokes.size, "strokes after one undo: ${edits.strokes}")
        assertSame(first, edits.strokes[0], "the first stroke survives")
        assertSame(second, edits.strokes[1], "the second stroke survives")
    }

    @Test
    fun `undo with no stroke changes nothing and never removes a crop or a turn`() {
        val edits = PhotoEdits.None.withCrop(CropRatio.Square).rotated()

        val undone = edits.undoStroke()

        assertSame(edits, undone, "undo with no stroke answers the same list")
        assertEquals(CropRatio.Square, undone.crop?.ratio, "the crop survives")
        assertEquals(1, undone.quarterTurns, "the turn survives")
    }

    @Test
    fun `undo removes only the last stroke and leaves the crop and turns in place`() {
        val edits =
            PhotoEdits.None
                .withStroke(stroke(0.1f))
                .withCrop(CropRatio.FourThree)
                .withStroke(stroke(0.2f))
                .rotated()
                .undoStroke()

        assertEquals(1, edits.strokes.size, "one stroke left")
        assertEquals(CropRatio.FourThree, edits.crop?.ratio, "the crop is still there")
        assertEquals(1, edits.quarterTurns, "the turn is still there")
    }

    @Test
    fun `every pen width and colour is carried by its stroke and earlier strokes keep their own`() {
        var edits = PhotoEdits.None
        val expected = mutableListOf<Pair<PenWidth, PenColour>>()
        for (width in PenWidth.entries) {
            for (colour in PenColour.entries) {
                edits = edits.withStroke(stroke(0.1f, width, colour))
                expected += width to colour
            }
        }

        assertEquals(15, edits.strokes.size, "3 widths x 5 colours")
        assertEquals(expected, edits.strokes.map { it.width to it.colour }, "each stroke's width and colour")
    }

    @Test
    fun `one crop at a time and a preset carries no rectangle`() {
        val free = NormRect(0.1f, 0.2f, 0.7f, 0.9f)
        val edits = PhotoEdits.None.withCrop(CropRatio.Free, free).withCrop(CropRatio.Square, free)

        assertEquals(1, edits.entries.count { it is EditEntry.Crop }, "entries: ${edits.entries}")
        assertEquals(null, edits.crop?.rect, "a preset has no stored rectangle")
        assertEquals(free, PhotoEdits.None.withCrop(CropRatio.Free, free).crop?.rect, "a free crop keeps its rectangle")
    }

    @Test
    fun `rotating turns the free crop rectangle with the image and four turns bring it back`() {
        val free = NormRect(0.1f, 0.2f, 0.7f, 0.9f)
        val once = PhotoEdits.None.withCrop(CropRatio.Free, free).rotated()

        val rect = once.crop?.rect
        assertEquals(NormRect(1f - 0.9f, 0.1f, 1f - 0.2f, 0.7f), rect, "one clockwise turn of $free")

        val full = once.rotated().rotated().rotated()
        assertEquals(0, full.quarterTurns, "four turns")
        val back = full.crop?.rect ?: error("no crop")
        assertEquals(free.left, back.left, 1e-5f, "left after four turns")
        assertEquals(free.top, back.top, 1e-5f, "top after four turns")
        assertEquals(free.right, back.right, 1e-5f, "right after four turns")
        assertEquals(free.bottom, back.bottom, 1e-5f, "bottom after four turns")
    }

    @Test
    fun `an empty list is empty and any entry makes it not`() {
        assertTrue(PhotoEdits.None.isEmpty, "None")
        assertEquals(false, PhotoEdits.None.rotated().isEmpty, "a turn is an edit")
        assertTrue(PhotoEdits.None.withCrop(CropRatio.Square).withoutCrop().isEmpty, "without its crop")
    }

    @Test
    fun `the preset shapes are named by their long and short side`() {
        assertEquals(listOf(false, false, true, true, true), CropRatio.entries.map { it.isFixed }, "fixed shapes")
        assertTrue(PenWidth.Thin.fraction < PenWidth.Medium.fraction, "thin < medium")
        assertTrue(PenWidth.Medium.fraction < PenWidth.Thick.fraction, "medium < thick")
    }
}
