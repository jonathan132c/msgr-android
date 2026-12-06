package app.msgr.android

import android.view.WindowManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.3-ANDROID AC8: the camera and the review each hold FLAG_SECURE whatever block_screenshots says (off by
 * default here) — two assertions, so a review that forgot its own hold is its own red.
 */
@RunWith(AndroidJUnit4::class)
class CameraFlagSecureTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(FakeCameraRule()).around(compose)

    private fun secure(): Boolean {
        var set = false
        compose.runOnUiThread {
            set = (compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        }
        return set
    }

    @Test
    fun cameraAndReviewAreSecure() {
        // The shell is secure until block_screenshots is read; wait for its clear flag, so the camera's is its own.
        compose.awaitNode(heading("Chats"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { !secure() }
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))
        assertTrue("camera: FLAG_SECURE not set", secure())

        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        // The camera's hold has left with its screen; what remains is the review's own.
        compose.awaitNoNode(hasTestTag(CameraTags.SCREEN))
        assertTrue("review: FLAG_SECURE not set", secure())
    }
}
