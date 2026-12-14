package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-31.23-ANDROID AC1: the text item's rules on the edit list (add, drag, pinch, retype, what a crop leaves). */
class PhotoEditsTextTest {
    private fun text(
        id: Long = 1L,
        body: String = "Hi",
        at: NormPoint = NormPoint(0.5f, 0.5f),
        scale: Float = 1f,
    ) = EditEntry.Text(id, body, at, scale)

    private fun dot() = EditEntry.Stroke(listOf(NormPoint(0.1f, 0.1f)), PenWidth.Thin, PenColour.White)

    @Test
    fun `add then drag then pinch leaves one text at its new place and size in the display font`() {
        val edits =
            PhotoEdits.None
                .withText(text())
                .movedText(1L, NormPoint(0.3f, 0.7f))
                .scaledText(1L, 2f)

        val only = edits.texts.single()
        assertEquals(NormPoint(0.3f, 0.7f), only.position, "position after the drag: $only")
        assertEquals(2f, only.scale, "scale after the pinch: $only")
        assertEquals(TextFont.Display, only.font, "font: $only")
        assertEquals("Hi", only.text, "the text is untouched by a drag or a pinch")
    }

    @Test
    fun `each scale bound is accepted and a pinch past it is clamped to it`() {
        val atMin = PhotoEdits.None.withText(text(scale = TextSizing.MIN_SCALE))
        val atMax = PhotoEdits.None.withText(text(scale = TextSizing.MAX_SCALE))
        assertEquals(TextSizing.MIN_SCALE, atMin.texts.single().scale, "the minimum itself is accepted")
        assertEquals(TextSizing.MAX_SCALE, atMax.texts.single().scale, "the maximum itself is accepted")

        val shrunk = PhotoEdits.None.withText(text()).scaledText(1L, 0.01f).texts.single().scale
        val grown = PhotoEdits.None.withText(text()).scaledText(1L, 100f).texts.single().scale
        assertEquals(TextSizing.MIN_SCALE, shrunk, "a pinch far below the minimum")
        assertEquals(TextSizing.MAX_SCALE, grown, "a pinch far above the maximum")
    }

    @Test
    fun `a drag outside the photo is clamped into the unit square`() {
        val moved = PhotoEdits.None.withText(text()).movedText(1L, NormPoint(-0.4f, 1.8f)).texts.single()

        assertEquals(NormPoint(0f, 1f), moved.position, "clamped position: $moved")
    }

    @Test
    fun `an unknown id changes nothing`() {
        val edits = PhotoEdits.None.withText(text())

        assertSame(edits, edits.movedText(9L, NormPoint(0.1f, 0.1f)), "move")
        assertSame(edits, edits.scaledText(9L, 2f), "scale")
        assertSame(edits, edits.editedText(9L, "other"), "retype")
        assertEquals(1, edits.withoutText(9L).texts.size, "remove")
    }

    @Test
    fun `retyping keeps the item and blank text removes it`() {
        val edits = PhotoEdits.None.withText(text())

        assertEquals("Hello", edits.editedText(1L, "Hello").texts.single().text, "retyped")
        assertTrue(edits.editedText(1L, "   ").isEmpty, "blank text removes the item")
        assertEquals(
            TextSizing.MAX_TEXT_CHARS,
            edits.editedText(1L, "x".repeat(TextSizing.MAX_TEXT_CHARS + 20)).texts.single().text.length,
            "an over-long retype is cut to the limit",
        )
    }

    @Test
    fun `a retype whose first characters up to the limit are blank removes the item instead of throwing`() {
        val edits = PhotoEdits.None.withText(text())
        val padded = " ".repeat(TextSizing.MAX_TEXT_CHARS) + "late"

        val after = edits.editedText(1L, padded)

        assertTrue(after.isEmpty, "only blank text fits the limit, so the item goes: $after")
    }

    @Test
    fun `the cut to the limit never splits a surrogate pair`() {
        val emoji = "😀"
        val edits = PhotoEdits.None.withText(text())
        val typed = "x".repeat(TextSizing.MAX_TEXT_CHARS - 1) + emoji

        val kept = edits.editedText(1L, typed).texts.single().text

        val expected = "x".repeat(TextSizing.MAX_TEXT_CHARS - 1)
        assertEquals(expected, kept, "the pair is dropped whole, length ${kept.length}")
        assertEquals(emoji, edits.editedText(1L, emoji).texts.single().text, "a short text is kept as typed")
    }

    @Test
    fun `crop rotate and undo stroke leave text and its source frame position untouched`() {
        val base = PhotoEdits.None.withText(text(at = NormPoint(0.2f, 0.9f))).withStroke(dot())

        val changed = base.withCrop(CropRatio.Square).rotated().rotated().rotated().undoStroke()

        assertEquals(base.texts, changed.texts, "the text entries are the very same values")
        assertEquals(NormPoint(0.2f, 0.9f), changed.texts.single().position, "still in the source frame")
        assertEquals(0, changed.strokes.size, "the undo took the stroke, not the text")
    }

    @Test
    fun `isTextOnly holds for text alone and fails for none and for a mixed list`() {
        assertFalse(PhotoEdits.None.isTextOnly, "None")
        assertTrue(PhotoEdits.None.withText(text()).withText(text(id = 2L)).isTextOnly, "two texts")
        assertFalse(PhotoEdits.None.withText(text()).rotated().isTextOnly, "text and a turn")
        assertFalse(PhotoEdits.None.withText(text()).withCrop(CropRatio.Square).isTextOnly, "text and a crop")
        assertFalse(PhotoEdits.None.withText(text()).withStroke(dot()).isTextOnly, "text and a stroke")
    }

    @Test
    fun `toString never contains the text`() {
        val secret = "meet me at the station"
        val entry = text(body = secret)

        assertFalse(entry.toString().contains("station"), "entry: $entry")
        assertFalse(PhotoEdits.None.withText(entry).toString().contains("station"), "list")
        assertTrue(entry.toString().contains("${secret.length} chars"), "the length is shown: $entry")
    }

    @Test
    fun `an item with blank or over-long text or a scale out of range is refused`() {
        assertThrows(IllegalArgumentException::class.java) { text(body = "  ") }
        assertThrows(IllegalArgumentException::class.java) { text(body = "x".repeat(TextSizing.MAX_TEXT_CHARS + 1)) }
        assertThrows(IllegalArgumentException::class.java) { text(scale = TextSizing.MIN_SCALE - 0.01f) }
        assertThrows(IllegalArgumentException::class.java) { text(scale = TextSizing.MAX_SCALE + 0.01f) }
        assertThrows(IllegalArgumentException::class.java) { text(at = NormPoint(1.1f, 0.5f)) }
        text(body = "x".repeat(TextSizing.MAX_TEXT_CHARS))
    }
}
