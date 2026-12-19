package app.msgr.android

import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.nav.cameraRoute
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.core.camera.CameraDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-31.11-ANDROID AC3, over the production Stories and camera destinations under a recording photo-picker stand-in:
 * in the camera opened from the Stories tab's New photo story button, the photo picker button hands off to the story
 * composer's picker (the New story screen's Photo tab, MSGR-23.8-ANDROID, asks for the photo at once), the composer
 * REPLACES the camera (Stories beneath it), no review route is ever reached and no capture is written. The control case, the chat list's camera, still opens the camera's own ImageOnly picker and stays on the camera
 * (green on the base).
 */
@RunWith(AndroidJUnit4::class)
class CameraStoriesPickerTest : CameraStoriesGraphTest() {
    private val pickerButton = described("Choose from your photos") and hasClickAction()

    @Test
    fun theStoriesCamerasPickerButtonOpensTheStoryComposersPickerInPlaceOfTheCamera() {
        host()
        tapNewPhotoStory()
        compose.awaitNode(hasTestTag(CameraTags.SCREEN))
        awaitRoute(MsgrRoutes.CAMERA)
        compose.awaitNode(pickerButton)

        compose.onNode(pickerButton).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { picker.requests.size == 1 }
        // MSGR-23.8-ANDROID's New story screen on its Photo tab asked for the photo (ImageOnly); a cancelled pick
        // leaves that screen open, and the camera is not beneath it.
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        val request = picker.pickRequests().single()
        assertEquals("the composer's photo launcher", PickVisualMedia.ImageOnly, request.mediaType)
        val routes = visits.map { it.route }
        assertEquals(
            "route sequence: $visits",
            listOf(MsgrRoutes.STORIES, MsgrRoutes.CAMERA, MsgrRoutes.STORY_COMPOSE),
            routes,
        )
        val composer = visits.single { it.route == MsgrRoutes.STORY_COMPOSE }
        assertEquals("the composer sits on Stories, the camera popped", MsgrRoutes.STORIES, composer.previous)
        assertFalse("a review route was reached: $visits", routes.contains(MsgrRoutes.CAMERA_REVIEW))
        assertTrue("the capture cache is not empty: ${captureFiles()}", captureFiles().isEmpty())
    }

    @Test
    fun theChatListsCameraKeepsItsOwnImageOnlyPickerAndStaysOnTheCamera() {
        host()
        compose.awaitNode(hasTestTag(StoriesTags.ROOT))
        compose.runOnUiThread { controller().navigate(cameraRoute(CameraDestination.ChatList)) }
        compose.awaitNode(hasTestTag(CameraTags.SCREEN))
        compose.awaitNode(pickerButton)

        compose.onNode(pickerButton).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { picker.requests.size == 1 }
        assertEquals("the camera's own launcher", PickVisualMedia.ImageOnly, picker.pickRequests().single().mediaType)
        compose.waitForIdle()
        assertEquals("the camera stays", MsgrRoutes.CAMERA, route())
        assertFalse("the composer was reached: $visits", visits.any { it.route == MsgrRoutes.STORY_COMPOSE })
    }
}
