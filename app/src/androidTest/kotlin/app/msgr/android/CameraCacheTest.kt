package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.3-ANDROID AC5: a capture that is discarded (review's Back) or closed (review's Close) leaves the capture
 * cache empty and MediaStore's image count unchanged. Without READ_MEDIA_IMAGES the count covers only images this app
 * contributed — exactly what a MediaStore write by the camera would add. The launch sweep of a file a killed process
 * left is proven across a real process start by CameraPrefsForceStopTest, and its handler by CaptureStoreSweepTest.
 */
@RunWith(AndroidJUnit4::class)
class CameraCacheTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(compose)

    @Test
    fun discardingFromTheReviewEmptiesTheCacheAndReturnsToTheCamera() {
        val before = mediaStoreImageCount()
        compose.openCameraFromChatList()
        takePhotoIntoReview()

        compose.onNode(described("Back to camera")).performClick()

        compose.awaitNode(described("Take photo"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture cache after discard", emptyList<String>(), captureFiles().map { it.name })
        assertEquals("MediaStore images after discard", before, mediaStoreImageCount())
    }

    @Test
    fun closingFromTheReviewEmptiesTheCacheAndLeavesTheCamera() {
        val before = mediaStoreImageCount()
        compose.openCameraFromChatList()
        takePhotoIntoReview()

        compose.onNode(described("Close")).performClick()

        compose.awaitNode(heading("Chats"))
        compose.awaitNoNode(hasTestTag(CameraTags.SCREEN))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("capture cache after close", emptyList<String>(), captureFiles().map { it.name })
        assertEquals("MediaStore images after close", before, mediaStoreImageCount())
    }

    private fun takePhotoIntoReview() {
        compose.awaitNode(described("Take photo"))
        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        assertEquals("captures while reviewing", 1, captureFiles().size)
    }
}
