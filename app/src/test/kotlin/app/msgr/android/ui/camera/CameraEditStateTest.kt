package app.msgr.android.ui.camera

import app.msgr.android.BuildConfig
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.CaptureSendResult
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.camera.TextSizing
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/** MSGR-31.22-ANDROID: what the review's edit tools hold between taps, with no Compose host. */
class CameraEditStateTest {
    private val line = listOf(NormPoint(0.1f, 0.1f), NormPoint(0.8f, 0.6f))

    @AfterEach
    fun clearProbe() {
        CameraEditProbe.onEdits = null
    }

    @Test
    fun `a new state is empty with the medium white pen and no tool on`() {
        val state = CameraEditState()

        assertTrue(state.edits.isEmpty, "edits ${state.edits}")
        assertEquals(EditTool.None, state.tool, "tool")
        assertEquals(PenWidth.Medium, state.penWidth, "default width")
        assertEquals(PenColour.White, state.penColour, "default colour")
        assertEquals(CropRatio.Original, state.ratio, "uncropped reads as Original")
        assertFalse(state.canUndo, "nothing to undo")
    }

    @Test
    fun `one tool at a time and a second tap turns it off`() {
        val state = CameraEditState()

        state.toggle(EditTool.Crop)
        assertEquals(EditTool.Crop, state.tool, "after Crop")
        state.toggle(EditTool.Draw)
        assertEquals(EditTool.Draw, state.tool, "Draw replaces Crop")
        state.toggle(EditTool.Draw)
        assertEquals(EditTool.None, state.tool, "Draw again turns it off")
    }

    @Test
    fun `a stroke carries the pen in use and undo takes the last back`() {
        val state = CameraEditState()
        state.selectWidth(PenWidth.Thick)
        state.selectColour(PenColour.InkPurple)
        state.addStroke(line)
        state.selectWidth(PenWidth.Thin)
        state.selectColour(PenColour.TintGreen)
        state.addStroke(line)

        assertEquals(listOf(PenWidth.Thick, PenWidth.Thin), state.edits.strokes.map { it.width }, "widths")
        assertEquals(listOf(PenColour.InkPurple, PenColour.TintGreen), state.edits.strokes.map { it.colour }, "colours")
        assertTrue(state.canUndo, "two strokes")

        state.undo()

        assertEquals(1, state.edits.strokes.size, "one undo")
        assertEquals(PenWidth.Thick, state.edits.strokes.single().width, "the first stroke is the one left")
        state.undo()
        state.undo()
        assertFalse(state.canUndo, "undo past empty changes nothing")
    }

    @Test
    fun `Original drops the crop and Free keeps a rectangle once chosen`() {
        val state = CameraEditState()
        val seed = NormRect(0.1f, 0.1f, 0.9f, 0.9f)

        state.selectRatio(CropRatio.Square)
        assertEquals(CropRatio.Square, state.ratio, "Square")
        state.selectRatio(CropRatio.Free, seed)
        assertEquals(seed, state.edits.crop?.rect, "Free starts from the preset's rectangle")
        val dragged = NormRect(0.2f, 0.2f, 0.7f, 0.8f)
        state.setFreeRect(dragged)
        state.selectRatio(CropRatio.Free, seed)
        assertEquals(dragged, state.edits.crop?.rect, "choosing Free again keeps the user's rectangle")
        state.selectRatio(CropRatio.Original)
        assertEquals(null, state.edits.crop, "Original is no crop at all")
    }

    @Test
    fun `nothing changes while a send is under way`() {
        var sending = false
        val state = CameraEditState { sending }
        state.addStroke(line)
        sending = true

        state.toggle(EditTool.Draw)
        state.rotate()
        state.selectRatio(CropRatio.Square)
        state.selectColour(PenColour.Warn1)
        state.selectWidth(PenWidth.Thick)
        state.addStroke(line)
        state.undo()

        assertEquals(EditTool.None, state.tool, "tool while sending")
        assertEquals(1, state.edits.strokes.size, "strokes while sending")
        assertEquals(0, state.edits.quarterTurns, "turns while sending")
        assertEquals(null, state.edits.crop, "crop while sending")
        assertEquals(PenColour.White, state.penColour, "colour while sending")
        assertEquals(PenWidth.Medium, state.penWidth, "width while sending")
    }

    @Test
    fun `committed edits are consumed so a retry cannot flatten them twice`() {
        var sending = false
        val state = CameraEditState { sending }
        state.toggle(EditTool.Draw)
        state.addStroke(line)
        state.rotate()

        // A send ran, flattened the edits into the stored capture and then failed: the route unfreezes the screen and
        // asks the state to forget them.
        sending = true
        sending = false
        state.commitConsumed()

        assertTrue(state.edits.isEmpty, "edits after commitConsumed: ${state.edits}")
        assertEquals(EditTool.None, state.tool, "tool after commitConsumed")
    }

    @Test
    fun `a failed send that had committed the edits consumes them and reloads the preview`() {
        val send = CameraSendState()
        val edits = CameraEditState()
        edits.addStroke(line)
        var reloads = 0

        val committed = CaptureSendResult(CaptureSendOutcome.Failed, editsCommitted = true)
        send.settle(committed, edits, onSent = {}) { reloads++ }

        assertTrue(edits.edits.isEmpty, "the committed edits are gone: ${edits.edits}")
        assertEquals(1, reloads, "the preview is read again once")
        assertEquals(CameraSendProblem.Failed, send.problem, "the sheet shows the failure")
    }

    @Test
    fun `a failed send before the replace keeps the edits and an enqueued one leaves the review`() {
        val send = CameraSendState()
        val edits = CameraEditState()
        edits.addStroke(line)
        var reloads = 0
        var sent = 0

        val early = CaptureSendResult(CaptureSendOutcome.Failed, editsCommitted = false)
        send.settle(early, edits, { sent++ }) { reloads++ }
        assertEquals(1, edits.edits.strokes.size, "the edits are kept for the retry")
        assertEquals(0, reloads, "nothing to reload")

        val went = CaptureSendResult(CaptureSendOutcome.Enqueued, editsCommitted = true)
        send.settle(went, edits, { sent++ }) { reloads++ }
        assertEquals(1, sent, "Enqueued leaves the review")
        assertEquals(0, reloads, "a send that went needs no reload")
    }

    @Test
    fun `every change is reported to the probe and a new capture starts empty`() {
        // The probe is a debug-only seam: a release build never calls it, so the release unit run skips this case.
        assumeTrue(BuildConfig.DEBUG, "the edit probe reports in debug builds only")
        val seen = mutableListOf<PhotoEdits>()
        CameraEditProbe.onEdits = { seen += it }
        val first = CameraEditState()
        first.rotate()
        first.addStroke(line)

        val second = CameraEditState()

        assertEquals(listOf(1, 2), seen.map { it.entries.size }, "list size in each report")
        assertEquals(1, seen.last().strokes.size, "the last report is the whole list")
        assertTrue(second.edits.isEmpty, "a new capture's state")
    }

    @Test
    fun `startText then typing adds one item at the centre and drag and pinch change that item`() {
        val state = CameraEditState()

        state.startText()
        assertEquals(EditTool.Text, state.tool, "tool")
        assertTrue(state.fieldOpen, "the field is open")
        state.typeText("H")
        state.typeText("Hi")
        val id = checkNotNull(state.selectedText) { "the typed item is selected" }
        state.moveText(id, NormPoint(0.3f, 0.7f))
        state.scaleText(id, 2f)

        val only = state.edits.texts.single()
        assertEquals("Hi", only.text, "one item, retyped not duplicated: ${state.edits}")
        assertEquals(NormPoint(0.3f, 0.7f), only.position, "position")
        assertEquals(2f, only.scale, "scale")
        assertEquals("Hi", state.selectedValue, "the field's value")
        state.closeText()
        assertFalse(state.fieldOpen, "Done closes the field")
        assertEquals(EditTool.Text, state.tool, "the tool stays on")
        assertEquals(id, state.selectedText, "the item stays selected for drag and pinch")
    }

    @Test
    fun `blank text removes the item and the next character adds a new one at the centre`() {
        val state = CameraEditState()
        state.startText()
        state.typeText("A")

        state.typeText("")

        assertTrue(state.edits.isEmpty, "the item is gone: ${state.edits}")
        assertEquals(null, state.selectedText, "nothing selected")
        state.typeText("B")
        assertEquals(NormPoint(0.5f, 0.5f), state.edits.texts.single().position, "a fresh item at the centre")
    }

    @Test
    fun `text whose first characters up to the limit are blank adds nothing and retyping to it removes the item`() {
        val state = CameraEditState()
        val padded = " ".repeat(TextSizing.MAX_TEXT_CHARS) + "late"
        state.startText()

        state.typeText(padded)
        assertTrue(state.edits.isEmpty, "a new item would be blank after the cut: ${state.edits}")
        assertEquals(null, state.selectedText, "nothing selected")

        state.typeText("Hi")
        state.typeText(padded)
        assertTrue(state.edits.isEmpty, "the retyped item is blank after the cut, so it goes: ${state.edits}")
        assertEquals(null, state.selectedText, "the removed item is no longer selected")
    }

    @Test
    fun `a gesture starting on an item grabs it without opening the field and moves that item`() {
        var sending = false
        val state = CameraEditState { sending }
        state.startText()
        state.typeText("One")
        val first = checkNotNull(state.selectedText)
        state.startText()
        state.typeText("Two")
        state.closeText()

        state.grabText(first)
        state.moveText(checkNotNull(state.selectedText), NormPoint(0.2f, 0.3f))

        assertEquals(first, state.selectedText, "the grabbed item is selected")
        assertFalse(state.fieldOpen, "a grab leaves the field closed")
        val grabbed = state.edits.texts.first { it.id == first }
        assertEquals(NormPoint(0.2f, 0.3f), grabbed.position, "the grabbed item moved")
        assertEquals(NormPoint(0.5f, 0.5f), state.edits.texts.last().position, "the other item stayed")
        state.grabText(99L)
        assertEquals(first, state.selectedText, "an unknown id changes nothing")
        sending = true
        state.grabText(state.edits.texts.last().id)
        assertEquals(first, state.selectedText, "no grab while sending")
    }

    @Test
    fun `a tap on an item selects it and a second item gets its own id`() {
        val state = CameraEditState()
        state.startText()
        state.typeText("One")
        val first = checkNotNull(state.selectedText)
        state.startText()
        state.typeText("Two")
        val second = checkNotNull(state.selectedText)

        state.selectText(first)

        assertEquals(2, state.edits.texts.size, "two items")
        assertTrue(first != second, "distinct ids $first $second")
        assertEquals(first, state.selectedText, "selected")
        assertEquals("One", state.selectedValue, "the field shows the tapped item")
        assertTrue(state.fieldOpen, "a tap reopens the field")
        state.selectText(99L)
        assertEquals(first, state.selectedText, "an unknown id changes nothing")
    }

    @Test
    fun `text mutators report to the probe and the Text tool excludes Crop and Draw`() {
        val state = CameraEditState()
        state.toggle(EditTool.Crop)
        state.toggle(EditTool.Text)
        assertEquals(EditTool.Text, state.tool, "Text replaces Crop")
        assertTrue(state.fieldOpen, "turning Text on opens the field")
        state.toggle(EditTool.Draw)
        assertEquals(EditTool.Draw, state.tool, "Draw replaces Text")
        assertFalse(state.fieldOpen, "the field closed with the tool")
        state.toggle(EditTool.Text)
        state.toggle(EditTool.Text)
        assertEquals(EditTool.None, state.tool, "a second tap turns Text off")
    }

    @Test
    fun `every text change reaches the probe`() {
        assumeTrue(BuildConfig.DEBUG, "the edit probe reports in debug builds only")
        val seen = mutableListOf<PhotoEdits>()
        CameraEditProbe.onEdits = { seen += it }
        val state = CameraEditState()

        state.startText()
        state.typeText("Hi")
        val id = checkNotNull(state.selectedText)
        state.moveText(id, NormPoint(0.2f, 0.2f))
        state.scaleText(id, 1.5f)

        assertEquals(3, seen.size, "type, move and scale each report once: $seen")
        assertEquals(1.5f, seen.last().texts.single().scale, "the last report is the whole list")
    }

    @Test
    fun `no text mutator does anything while a send is under way`() {
        var sending = false
        val state = CameraEditState { sending }
        state.startText()
        state.typeText("Hi")
        val id = checkNotNull(state.selectedText)
        sending = true

        state.typeText("Hello")
        state.moveText(id, NormPoint(0.1f, 0.1f))
        state.scaleText(id, 3f)
        state.startText()
        state.selectText(id)
        state.toggle(EditTool.Text)

        val only = state.edits.texts.single()
        assertEquals("Hi", only.text, "text while sending")
        assertEquals(NormPoint(0.5f, 0.5f), only.position, "position while sending")
        assertEquals(1f, only.scale, "scale while sending")
        assertEquals(EditTool.Text, state.tool, "tool while sending")
    }

    @Test
    fun `committed edits clear the text selection and the list`() {
        val state = CameraEditState()
        state.startText()
        state.typeText("Hi")

        state.commitConsumed()

        assertTrue(state.edits.isEmpty, "list: ${state.edits}")
        assertEquals(null, state.selectedText, "selection")
        assertFalse(state.fieldOpen, "field")
        assertEquals(EditTool.None, state.tool, "tool")
    }
}
