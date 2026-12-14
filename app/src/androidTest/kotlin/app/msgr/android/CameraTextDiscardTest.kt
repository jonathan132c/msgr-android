package app.msgr.android

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.23-ANDROID AC3, through MainActivity over the fake camera: with text added, the back chevron ("Retake") shows
 * the camera and the capture and record-temp directories are EMPTY (read from the file system, waited on that signal),
 * for a photo AND a clip; the next capture starts with Add text Off and no text. The ciphertext is byte-identical while
 * the text is only typed (nothing is written before Send). Separately, Back while the field is open closes only the
 * field: the next Back asks "Discard photo?" and Discard lands on Chats with the directory empty.
 */
@RunWith(AndroidJUnit4::class)
class CameraTextDiscardTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val probe = EditProbeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(probe).around(compose)

    private fun systemBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun addText(done: Boolean = true) {
        compose.onNode(described("Add text")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performTextInput("Hi")
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.texts.size == 1 }
        if (done) compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performImeAction()
    }

    private fun retakeShowsTheCameraWithEmptyDirectories() {
        compose.onNode(described("Retake")).performClick()

        compose.awaitNode(described("Take photo"))
        compose.awaitNode(hasTestTag(CameraTags.SCREEN))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() && recordTempDir().list().orEmpty().isEmpty() }
        assertEquals("capture directory after Retake", emptyList<String>(), captureFiles().map { it.name })
        assertEquals("temp directory after Retake", emptyList<String>(), recordTempDir().list().orEmpty().toList())
    }

    @Test
    fun retakeAfterTextOnAPhotoShowsTheCameraEmptiesTheDirectoriesAndTheNextCaptureStartsClean() {
        compose.reviewPhoto()
        val before = captureFiles().single().readBytes()

        addText()
        assertArrayEquals("the stored capture's ciphertext while text is only typed", before, captureFiles().single().readBytes())
        retakeShowsTheCameraWithEmptyDirectories()

        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        compose.onNode(described("Add text")).assertIsOff()
        // The probe reports only on a change and the new capture's fresh edit state has made none, so its last
        // value is still the retaken photo's; the text layer shows the new state's items once the tool is on.
        compose.onNode(described("Add text")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.onAllNodes(hasTestTag(CameraTags.EDIT_TEXT_ITEM)).assertCountEquals(0)
    }

    @Test
    fun retakeAfterTextOnAClipShowsTheCameraAndEmptiesTheDirectories() {
        compose.reviewVideo()

        addText()
        retakeShowsTheCameraWithEmptyDirectories()
    }

    @Test
    fun backWhileTheFieldIsOpenClosesOnlyTheFieldThenBackAsksAndDiscardEmptiesTheDirectory() {
        compose.reviewPhoto()
        addText(done = false)

        systemBack()
        compose.awaitNoNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.onAllNodes(hasText("Discard photo?")).assertCountEquals(0)
        assertEquals("the capture is kept", 1, captureFiles().size)
        assertEquals("the text is kept", 1, probe.latest.texts.size)

        systemBack()
        compose.awaitNode(hasText("Discard photo?"))
        compose.onNode(hasText("Discard")).performClick()

        compose.awaitNode(heading("Chats"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture directory after Discard", emptyList<String>(), captureFiles().map { it.name })
    }
}
