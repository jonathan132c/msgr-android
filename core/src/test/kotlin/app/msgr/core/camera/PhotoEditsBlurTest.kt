package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-31.9-ANDROID AC1/AC3: the blur area's rules on the edit list (add, remove, flags, ids, what is printed). */
class PhotoEditsBlurTest {
    private val left = NormRect(0.1f, 0.2f, 0.3f, 0.4f)
    private val right = NormRect(0.6f, 0.2f, 0.8f, 0.4f)

    @Test
    fun `detected faces become blur entries in order with ids from one and the detected flag`() {
        val edits = PhotoEdits.None.withBlurs(listOf(left, right))

        assertEquals(listOf(1L, 2L), edits.blurs.map { it.id }, "ids: ${edits.blurs}")
        assertEquals(listOf(left, right), edits.blurs.map { it.rect }, "rects in detection order")
        assertTrue(edits.blurs.all { it.detected }, "a detected area says so: ${edits.blurs}")
        assertTrue(edits.hasBlur, "hasBlur after adding")
    }

    @Test
    fun `a dragged area is not detected and its id continues from the highest`() {
        val edits = PhotoEdits.None.withBlurs(listOf(left, right)).withBlur(NormRect(0.1f, 0.7f, 0.3f, 0.9f))

        val dragged = edits.blurs.last()
        assertEquals(3L, dragged.id, "the next id after two detections: $dragged")
        assertFalse(dragged.detected, "a dragged area is not detected: $dragged")
    }

    @Test
    fun `an id is never reused after the highest blur is removed and another is added`() {
        val edits = PhotoEdits.None.withBlurs(listOf(left, right)).withoutBlur(1L).withBlur(left)

        assertEquals(listOf(2L, 3L), edits.blurs.map { it.id }, "ids after remove 1 then add: ${edits.blurs}")
    }

    @Test
    fun `removing one id keeps the others and an unknown id changes nothing`() {
        val edits = PhotoEdits.None.withBlurs(listOf(left, right))

        assertEquals(listOf(2L), edits.withoutBlur(1L).blurs.map { it.id }, "after removing 1")
        assertEquals(edits.entries, edits.withoutBlur(99L).entries, "an unknown id")
    }

    @Test
    fun `removing every blur leaves the other entries in place`() {
        val stroke = EditEntry.Stroke(listOf(NormPoint(0.5f, 0.5f)), PenWidth.Thin, PenColour.White)
        val edits = PhotoEdits.None.withStroke(stroke).withBlurs(listOf(left, right)).rotated().withoutBlurs()

        assertFalse(edits.hasBlur, "no blur left: ${edits.entries}")
        assertSame(stroke, edits.strokes.single(), "the stroke stays")
        assertEquals(1, edits.quarterTurns, "the turn stays")
    }

    @Test
    fun `a blur is not text and a list holding one is not text only`() {
        val text = EditEntry.Text(1L, "Hi", NormPoint(0.5f, 0.5f), 1f)
        val edits = PhotoEdits.None.withText(text).withBlurs(listOf(left))

        assertFalse(edits.isTextOnly, "a video carrying a blur is refused by the pipeline's text-only rule")
        assertFalse(PhotoEdits.None.withBlurs(listOf(left)).isTextOnly, "blur alone is not text only")
    }

    @Test
    fun `toString prints the id and the flag but never a coordinate`() {
        val edits = PhotoEdits.None.withBlurs(listOf(NormRect(0.123456f, 0.2f, 0.3f, 0.4f)))
        val printed = edits.blurs.single().toString()

        assertEquals("Blur(#1, detected=true)", printed)
        assertFalse(printed.contains("0.1234"), "no coordinate in: $printed")
    }
}
