package app.msgr.android

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.19-ANDROID AC5, through MainActivity over the fake camera: closing an unsent capture (system Back, or a swipe
 * down on it) asks "Discard photo?" ("Discard video?" for a clip) exactly once — a second Back dismisses the question
 * (Keep editing) and never stacks another; Discard empties the capture directory and leaves the camera for the chat list
 * with MediaStore unchanged; Retake returns to the camera with no question. Before this ticket system Back discarded
 * silently, so the first test is red on the base. Every wait is on the effect's own node or file, bounded.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class CameraDiscardTest {
    private val camera = FakeCameraRule()

    // Queue effect resumptions so the test clock drains composition on the main thread. With the default unconfined
    // effect dispatcher, an effect returning from an IO hop resumed the recomposer on that worker, and the review's
    // SecureWindow dispose (clearFlags) threw CalledFromWrongThreadException (MSGR-23.8-ANDROID gate, twice).
    private val compose = createAndroidComposeRule<MainActivity>(effectContext = StandardTestDispatcher())

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(compose)

    private fun asks(title: String) = compose.onAllNodes(hasText(title))

    private fun systemBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun photoReview() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))
        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
    }

    private fun videoReview() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Video"))
        compose.onNode(described("Video")).performClick()
        compose.awaitNode(described("Start recording"))
        compose.onNode(described("Start recording")).performClick()
        compose.awaitNode(described("Stop recording"))
        compose.onNode(described("Stop recording")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_VIDEO))
    }

    @Test
    fun systemBackAsksDiscardPhotoOnceAndASecondBackKeepsEditing() {
        photoReview()

        systemBack()
        compose.awaitNode(hasText("Discard photo?"))
        asks("Discard photo?").assertCountEquals(1)
        systemBack()

        compose.awaitNoNode(hasText("Discard photo?"))
        asks("Discard photo?").assertCountEquals(0)
        compose.onNodeWithTag(CameraTags.REVIEW).assertExists()
        assertEquals("the capture is kept while editing", 1, captureFiles().size)
    }

    @Test
    fun aClipAsksDiscardVideo() {
        videoReview()

        systemBack()

        compose.awaitNode(hasText("Discard video?"))
        asks("Discard video?").assertCountEquals(1)
        asks("Discard photo?").assertCountEquals(0)
    }

    @Test
    fun discardEmptiesTheCaptureDirectoryAndLeavesTheCameraWithMediaStoreUnchanged() {
        val before = mediaStoreImageCount()
        photoReview()

        systemBack()
        compose.awaitNode(hasText("Discard photo?"))
        compose.onNode(hasText("Discard")).performClick()

        compose.awaitNode(heading("Chats"))
        compose.awaitNoNode(hasTestTag(CameraTags.SCREEN))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture directory after Discard", emptyList<String>(), captureFiles().map { it.name })
        assertEquals("temp directory after Discard", emptyList<String>(), recordTempDir().list().orEmpty().toList())
        assertEquals("MediaStore images after Discard", before, mediaStoreImageCount())
    }

    @Test
    fun keepEditingDismissesTheQuestionAndKeepsTheCapture() {
        photoReview()

        systemBack()
        compose.awaitNode(hasText("Keep editing"))
        compose.onNode(hasText("Keep editing")).performClick()

        compose.awaitNoNode(hasText("Discard photo?"))
        compose.onNodeWithTag(CameraTags.REVIEW_IMAGE).assertExists()
        assertEquals("the capture is kept", 1, captureFiles().size)
    }

    @Test
    fun aSwipeDownOnTheCaptureAsksToo() {
        photoReview()

        compose.onNodeWithTag(CameraTags.REVIEW_CAPTURE).performTouchInput { swipeDown() }

        compose.awaitNode(hasText("Discard photo?"))
        asks("Discard photo?").assertCountEquals(1)
    }

    @Test
    fun retakeReturnsToTheCameraWithNoQuestionAndAnEmptyDirectory() {
        photoReview()

        compose.onNode(described("Retake")).performClick()

        compose.awaitNode(described("Take photo"))
        asks("Discard photo?").assertCountEquals(0)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture directory after Retake", emptyList<String>(), captureFiles().map { it.name })
    }
}
