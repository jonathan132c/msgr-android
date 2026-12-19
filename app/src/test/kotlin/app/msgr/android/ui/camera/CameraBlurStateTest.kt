package app.msgr.android.ui.camera

import app.msgr.android.BuildConfig
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PhotoEdits
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/** MSGR-31.9-ANDROID: what Blur faces holds between taps, with no Compose host. */
class CameraBlurStateTest {
    private val faceA = NormRect(0.1f, 0.2f, 0.3f, 0.4f)
    private val faceB = NormRect(0.6f, 0.2f, 0.8f, 0.4f)
    private val dragged = NormRect(0.1f, 0.7f, 0.3f, 0.9f)

    @AfterEach
    fun clearProbe() {
        CameraEditProbe.onEdits = null
    }

    @Test
    fun `turning Blur faces on asks for a detection and adds no area by itself`() {
        val state = CameraEditState()
        val before = state.blurGeneration

        state.toggleBlur()

        assertTrue(state.blurOn, "on after the tap")
        assertEquals(before + 1, state.blurGeneration, "a new generation names the detection to run")
        assertFalse(state.edits.hasBlur, "no area until the detector answers")
    }

    @Test
    fun `the detector's answer for the current generation becomes detected areas, once`() {
        val state = CameraEditState()
        state.toggleBlur()
        val generation = state.blurGeneration

        state.detected(generation, listOf(faceA, faceB))
        state.detected(generation, listOf(faceA, faceB))

        assertEquals(listOf(faceA, faceB), state.edits.blurs.map { it.rect }, "areas: ${state.edits.blurs}")
        assertTrue(state.edits.blurs.all { it.detected }, "detected flag")
    }

    @Test
    fun `an answer for a stale generation adds nothing`() {
        val state = CameraEditState()
        state.toggleBlur()
        val stale = state.blurGeneration
        state.toggleBlur()
        state.toggleBlur()

        state.detected(stale, listOf(faceA))

        assertTrue(state.blurOn, "on again")
        assertFalse(state.edits.hasBlur, "the old generation's answer is dropped: ${state.edits.blurs}")
    }

    @Test
    fun `an explicit stop before the detector answers drops the late answer`() {
        val state = CameraEditState()
        state.toggleBlur()
        val asked = state.blurGeneration

        state.toggleBlur()
        state.detected(asked, listOf(faceA, faceB))

        assertFalse(state.blurOn, "off after the second tap")
        assertFalse(state.edits.hasBlur, "a late answer after the stop adds nothing: ${state.edits.blurs}")
    }

    @Test
    fun `an answer with no face is a settled detection that adds nothing and allows a dragged area`() {
        val state = CameraEditState()
        state.toggleBlur()

        state.detected(state.blurGeneration, emptyList())
        state.addBlur(dragged)

        assertEquals(1, state.edits.blurs.size, "only the dragged area: ${state.edits.blurs}")
        assertFalse(state.edits.blurs.single().detected, "a dragged area is not detected")
    }

    @Test
    fun `turning Blur faces off removes every blur area and only those`() {
        val state = CameraEditState()
        state.addStroke(listOf(NormPoint(0.5f, 0.5f)))
        state.toggleBlur()
        state.detected(state.blurGeneration, listOf(faceA, faceB))
        state.addBlur(dragged)
        assertEquals(3, state.edits.blurs.size, "three areas before")

        state.toggleBlur()

        assertFalse(state.edits.hasBlur, "no blur after the stop")
        assertEquals(1, state.edits.strokes.size, "the stroke stays")
    }

    @Test
    fun `a tap removes one area and keeps the others`() {
        val state = CameraEditState()
        state.toggleBlur()
        state.detected(state.blurGeneration, listOf(faceA, faceB))
        state.addBlur(dragged)

        state.removeBlur(1L)

        assertEquals(listOf(2L, 3L), state.edits.blurs.map { it.id }, "after removing the first: ${state.edits.blurs}")
    }

    @Test
    fun `a dragged area is refused while Blur faces is off`() {
        val state = CameraEditState()

        state.addBlur(dragged)

        assertFalse(state.edits.hasBlur, "no area without the switch on")
    }

    @Test
    fun `Blur faces is independent of the one exclusive tool`() {
        val state = CameraEditState()
        state.toggleBlur()

        state.toggle(EditTool.Crop)
        assertTrue(state.blurOn, "Crop does not turn Blur faces off")
        state.toggle(EditTool.Draw)
        assertTrue(state.blurOn, "Draw does not either")
        assertEquals(EditTool.Draw, state.tool, "the exclusive tool is still Draw")
        state.toggleBlur()
        assertEquals(EditTool.Draw, state.tool, "turning Blur faces off leaves the tool alone")
    }

    @Test
    fun `every blur mutator is ignored while a send is under way`() {
        var sending = false
        val state = CameraEditState(frozen = { sending })
        state.toggleBlur()
        state.detected(state.blurGeneration, listOf(faceA, faceB))
        sending = true

        state.toggleBlur()
        state.addBlur(dragged)
        state.removeBlur(1L)
        state.detected(state.blurGeneration, listOf(dragged))

        assertTrue(state.blurOn, "the switch stays on")
        assertEquals(listOf(1L, 2L), state.edits.blurs.map { it.id }, "the list is untouched: ${state.edits.blurs}")
    }

    @Test
    fun `a send that flattened the edits and failed clears the switch and the list`() {
        val state = CameraEditState()
        state.toggleBlur()
        state.detected(state.blurGeneration, listOf(faceA))
        val generation = state.blurGeneration

        state.commitConsumed()

        assertFalse(state.blurOn, "Blur faces is off again")
        assertEquals(PhotoEdits.None.entries, state.edits.entries, "an empty list so a retry blurs nothing twice")
        state.detected(generation, listOf(faceB))
        assertFalse(state.edits.hasBlur, "a detection still on its way is dropped")
    }

    // MSGR-11.278-ANDROID nit 3: a detection that succeeded and found nothing is told apart from a failed one.
    @Test
    fun `an empty answer is no faces found and not a failure`() {
        val state = CameraEditState()
        state.toggleBlur()

        state.detected(state.blurGeneration, emptyList())

        assertTrue(state.blurNoFaces, "a successful empty detection says so")
        assertFalse(state.blurFailed, "and is not the failed line")
        assertFalse(state.detecting, "the detection is answered, so Send is free")
    }

    @Test
    fun `a failed answer is the failed line and not no faces found`() {
        val state = CameraEditState()
        state.toggleBlur()

        state.detected(state.blurGeneration, null)

        assertTrue(state.blurFailed, "null is a failure or timeout")
        assertFalse(state.blurNoFaces, "never both lines")
    }

    @Test
    fun `an answer with faces shows neither line, and a stale empty answer changes nothing`() {
        val state = CameraEditState()
        state.toggleBlur()
        val stale = state.blurGeneration
        state.toggleBlur()
        state.toggleBlur()

        state.detected(stale, emptyList())
        assertFalse(state.blurNoFaces, "a stale generation's empty answer is dropped")

        state.detected(state.blurGeneration, listOf(faceA))
        assertFalse(state.blurNoFaces, "faces found: no no-faces line")
        assertFalse(state.blurFailed, "faces found: no failed line")
    }

    @Test
    fun `turning Blur faces off or a consumed send clears the no faces line`() {
        val state = CameraEditState()
        state.toggleBlur()
        state.detected(state.blurGeneration, emptyList())

        state.toggleBlur()
        assertFalse(state.blurNoFaces, "off clears it")

        state.toggleBlur()
        state.detected(state.blurGeneration, emptyList())
        assertTrue(state.blurNoFaces, "on again, empty again")
        state.commitConsumed()
        assertFalse(state.blurNoFaces, "a consumed send clears it")
    }

    @Test
    fun `the probe reports every blur change`() {
        assumeTrue(BuildConfig.DEBUG, "the probe reports in debug builds only")
        val seen = mutableListOf<Int>()
        CameraEditProbe.onEdits = { seen += it.blurs.size }
        val state = CameraEditState()

        state.toggleBlur()
        state.detected(state.blurGeneration, listOf(faceA, faceB))
        state.addBlur(dragged)
        state.removeBlur(1L)
        state.toggleBlur()

        assertEquals(listOf(2, 3, 2, 0), seen, "blur counts after each change")
    }
}
