package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.msgr.android.ui.camera.CameraEditProbe
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.PhotoEdits
import org.junit.rules.ExternalResource

/** MSGR-31.22-ANDROID: the edit suites' shared steps over MainActivity and the fake camera. */

/** Opens the camera from the chat list, takes the fake photo and waits for the review's image. */
internal fun ComposeTestRule.reviewPhoto() {
    openCameraFromChatList()
    awaitNode(described("Take photo"))
    onNode(described("Take photo")).performClick()
    awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
}

/** Opens the camera, records a clip with the fake recorder and waits for the review's video. */
internal fun ComposeTestRule.reviewVideo() {
    openCameraFromChatList()
    awaitNode(described("Video"))
    onNode(described("Video")).performClick()
    awaitNode(described("Start recording"))
    onNode(described("Start recording")).performClick()
    awaitNode(described("Stop recording"))
    onNode(described("Stop recording")).performClick()
    awaitNode(hasTestTag(CameraTags.REVIEW_VIDEO))
}

/** One freehand drag across the edit canvas (Draw must be on): from 30 % / 30 % to 70 % / 60 %. */
internal fun ComposeTestRule.dragAStroke(down: Boolean = false) {
    onNodeWithTag(CameraTags.EDIT_CANVAS).performTouchInput {
        val start = Offset(width * 0.3f, height * if (down) 0.2f else 0.3f)
        val end = Offset(width * 0.7f, height * if (down) 0.8f else 0.6f)
        swipe(start, end, STROKE_MS)
    }
}

private const val STROKE_MS = 300L

/** Records the edit list the review reports after every change (the debug-only [CameraEditProbe]). */
internal class EditProbeRule : ExternalResource() {
    @Volatile
    var latest: PhotoEdits = PhotoEdits.None
        private set

    override fun before() {
        latest = PhotoEdits.None
        CameraEditProbe.onEdits = { latest = it }
    }

    override fun after() {
        CameraEditProbe.onEdits = null
    }
}
