package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.devices.CameraProblem
import app.msgr.android.ui.devices.LinkCameraExplanation
import app.msgr.android.ui.devices.LinkedDevicesTags
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The link scanner without a viewfinder (MSGR-11.31): a refused CAMERA explains why and offers "Allow camera" (the
 * runtime ask again) and "Open Settings"; a camera that could not be bound offers "Try again". Each action is a 44dp
 * target and reaches exactly its own callback. Pure composable, so no camera and no permission dialog are involved.
 */
@RunWith(AndroidJUnit4::class)
class LinkCameraExplanationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val taps = CopyOnWriteArrayList<String>()

    private fun show(problem: CameraProblem) {
        compose.setContent {
            MsgrTheme {
                LinkCameraExplanation(
                    problem = problem,
                    onGrant = { taps += "grant" },
                    onOpenSettings = { taps += "settings" },
                    onRetry = { taps += "retry" },
                )
            }
        }
    }

    @Test
    fun aRefusedCameraOffersAllowCameraAndOpenSettings() {
        show(CameraProblem.Denied)

        val rationale = hasText("camera is needed", substring = true)
        compose.onNode(hasTestTag(LinkedDevicesTags.CAMERA_DENIED) and rationale).assertExists()
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.CAMERA_RETRY)).assertCountEquals(0)
        compose.onNode(hasTestTag(LinkedDevicesTags.CAMERA_ALLOW) and hasText("Allow camera"))
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { taps.size == 1 }
        compose.onNode(hasTestTag(LinkedDevicesTags.CAMERA_SETTINGS) and hasText("Open Settings"))
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { taps.size == 2 }

        assertEquals("taps", listOf("grant", "settings"), taps.toList())
    }

    @Test
    fun anUnavailableCameraOffersTryAgain() {
        show(CameraProblem.Unavailable)

        val why = hasText("could not be started", substring = true)
        compose.onNode(hasTestTag(LinkedDevicesTags.CAMERA_FAILED) and why).assertExists()
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.CAMERA_ALLOW)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.CAMERA_SETTINGS)).assertCountEquals(0)
        compose.onNode(hasTestTag(LinkedDevicesTags.CAMERA_RETRY) and hasText("Try again"))
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { taps.isNotEmpty() }

        assertEquals("taps", listOf("retry"), taps.toList())
    }
}
