package app.msgr.android

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.CropRatio
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.22-ANDROID AC2, through MainActivity over the fake camera: with edits made (a Square crop, a turn and a
 * stroke) the back chevron ("Retake") shows the camera and the capture directory empties, and the next capture starts
 * with no edits; system Back then Discard empties the directory too and Keep editing keeps the edits; a downward stroke in
 * Draw mode is a stroke, never the swipe that asks to discard. The unsent edits also leave the stored capture's
 * ciphertext byte-identical (nothing is written before Send). Every wait is on its effect's own node or file, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraEditDiscardTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val probe = EditProbeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(probe).around(compose)

    private fun systemBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    /** A Square crop, one turn and one stroke: every edit the toolbar offers that changes the pixels. */
    private fun makeEdits() {
        compose.onNode(described("Crop and rotate")).performClick()
        compose.onNode(described("Square")).performClick()
        compose.onNode(described("Rotate")).performClick()
        compose.onNode(described("Draw")).performClick()
        compose.dragAStroke()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.size == 1 }
        val edits = probe.latest
        assertEquals("the crop made: $edits", CropRatio.Square, edits.crop?.ratio)
        assertEquals("the turns made: $edits", 1, edits.quarterTurns)
    }

    @Test
    fun retakeAfterEditsShowsTheCameraEmptiesTheDirectoryAndTheNextCaptureStartsClean() {
        compose.reviewPhoto()
        val before = captureFiles().single().readBytes()

        makeEdits()
        assertArrayEquals("the stored capture's ciphertext while only edited", before, captureFiles().single().readBytes())
        compose.onNode(described("Retake")).performClick()

        compose.awaitNode(described("Take photo"))
        compose.awaitNode(hasTestTag(CameraTags.SCREEN))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture directory after Back", emptyList<String>(), captureFiles().map { it.name })
        assertEquals("temp directory after Back", emptyList<String>(), recordTempDir().list().orEmpty().toList())

        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        compose.onNode(described("Crop and rotate")).assertIsOff()
        compose.onNode(described("Draw")).assertIsOff()
        compose.onNode(described("Draw")).performClick()
        compose.onAllNodesWithContentDescription("Undo stroke").assertCountEquals(1)
        compose.onNode(described("Undo stroke")).assertIsNotEnabled()
    }

    @Test
    fun systemBackAndDiscardWithEditsEmptiesTheDirectory() {
        compose.reviewPhoto()
        makeEdits()

        systemBack()
        compose.awaitNode(hasText("Discard photo?"))
        compose.onNode(hasText("Discard")).performClick()

        compose.awaitNode(heading("Chats"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture directory after Discard", emptyList<String>(), captureFiles().map { it.name })
    }

    @Test
    fun keepEditingKeepsTheEditsAndTheCapture() {
        compose.reviewPhoto()
        makeEdits()

        systemBack()
        compose.awaitNode(hasText("Keep editing"))
        compose.onNode(hasText("Keep editing")).performClick()

        compose.awaitNoNode(hasText("Discard photo?"))
        compose.onNodeWithTag(CameraTags.EDIT_CANVAS).assertExists()
        assertEquals("the edits kept", 1, probe.latest.strokes.size)
        assertEquals("the capture kept", 1, captureFiles().size)
    }

    @Test
    fun aDownwardStrokeInDrawModeDrawsAndNeverAsksToDiscard() {
        compose.reviewPhoto()
        compose.onNode(described("Draw")).performClick()

        compose.dragAStroke(down = true)

        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.size == 1 }
        compose.onAllNodes(hasText("Discard photo?")).assertCountEquals(0)
        assertEquals("the capture is kept", 1, captureFiles().size)
    }

    // MSGR-31.9-ANDROID: with Blur faces on a drag adds an area (the fake photo has no face to find), and nothing of it
    // outlives the capture.
    @Test
    fun aDownwardDragWithBlurFacesOnAddsAnAreaAndNeverAsksToDiscard() {
        compose.reviewPhoto()
        compose.onNode(described("Blur faces")).performClick()

        compose.dragAStroke(down = true)

        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.blurs.size == 1 }
        compose.onAllNodes(hasText("Discard photo?")).assertCountEquals(0)
        assertEquals("the capture is kept", 1, captureFiles().size)
    }

    @Test
    fun backAfterBlurringDiscardsTheCaptureAndTheNextOneStartsWithNoBlur() {
        compose.reviewPhoto()
        compose.onNode(described("Blur faces")).performClick()
        compose.dragAStroke(down = true)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.blurs.size == 1 }

        systemBack()
        compose.awaitNode(hasText("Discard photo?"))
        compose.onNode(hasText("Discard")).performClick()

        compose.awaitNode(heading("Chats"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture directory after Discard", emptyList<String>(), captureFiles().map { it.name })
        compose.reviewPhoto()
        compose.onNode(described("Blur faces")).assertIsOff()
        compose.onAllNodesWithTag(CameraTags.EDIT_BLUR_AREA).assertCountEquals(0)
    }
}
