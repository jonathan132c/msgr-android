package app.msgr.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.3-ANDROID AC3: with CAMERA refused, the camera shows the in-screen message and Open Settings, and binds no
 * preview — the bind count, not only the message, tells "no preview bound" apart from a black viewfinder.
 */
@RunWith(AndroidJUnit4::class)
class CameraPermissionTest {
    private val camera = FakeCameraRule(granted = false)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(compose)

    @Test
    fun deniedCameraShowsTheMessageAndOpenSettingsAndBindsNothing() {
        compose.openCameraFromChatList()
        compose.awaitNode(hasTestTag(CameraTags.DENIED))

        assertEquals("permission requests", listOf(listOf(CAMERA_PERMISSION)), camera.requests)
        compose.onNode(hasTestTag(CameraTags.OPEN_SETTINGS)).assertHeightIsAtLeast(44.dp)
        assertEquals("camera binds while refused", emptyList<Any>(), camera.session.binds)
        // Close stays available so a refused camera is never a dead end.
        compose.onNode(described("Close camera")).assertHeightIsAtLeast(44.dp)
        compose.awaitNoNode(described("Zoom 1×"))
    }

    @Test
    fun openSettingsOpensTheAppDetailsPage() {
        compose.openCameraFromChatList()
        compose.awaitNode(hasTestTag(CameraTags.OPEN_SETTINGS))

        compose.onNode(hasTestTag(CameraTags.OPEN_SETTINGS)).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { camera.settingsOpened.isNotEmpty() }
        assertEquals("settings pages opened", listOf(targetContext().packageName), camera.settingsOpened)
        assertEquals("camera binds while refused", emptyList<Any>(), camera.session.binds)
    }
}
