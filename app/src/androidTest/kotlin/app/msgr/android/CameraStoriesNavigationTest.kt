package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.core.camera.CameraDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-31.11-ANDROID AC4, over the production Stories and camera destinations: ONE tap on New photo story navigates to
 * the single camera route with the `stories` destination argument, on top of the Stories tab (not a menu, not the
 * composer), and the graph holds no other camera route — `chats/camera` is registered once, and only the camera and
 * its review live under that path. Red on the base, where the tap opens a menu and the route stays Stories.
 */
@RunWith(AndroidJUnit4::class)
class CameraStoriesNavigationTest : CameraStoriesGraphTest() {
    @Test
    fun newPhotoStoryNavigatesToTheOneCameraRouteWithTheStoriesArgumentOnTopOfStories() {
        host()

        tapNewPhotoStory()

        awaitRoute(MsgrRoutes.CAMERA)
        compose.awaitNode(hasTestTag(CameraTags.SCREEN))
        val entry = compose.runOnIdle { controller().currentBackStackEntry }
        assertEquals(
            "the destination argument",
            CameraDestination.Stories.token,
            entry?.arguments?.getString(CameraDestination.ARG),
        )
        assertEquals("the entry beneath the camera", MsgrRoutes.STORIES, visits.last().previous)
        assertFalse("the composer was opened: $visits", visits.any { it.route == MsgrRoutes.STORY_COMPOSE })
        assertEquals("the route sequence", listOf(MsgrRoutes.STORIES, MsgrRoutes.CAMERA), visits.map { it.route })
    }

    @Test
    fun noOtherCameraRouteExistsInTheStoriesGraph() {
        host()
        compose.awaitNode(hasTestTag(StoriesTags.ROOT))

        val routes = compose.runOnIdle { controller().graph.mapNotNull { it.route } }

        val camera = routes.filter { it.substringBefore('?') == "chats/camera" }
        assertEquals("camera routes in $routes", listOf(MsgrRoutes.CAMERA), camera)
        val underIt = routes.filter { it.startsWith("chats/camera") }.sorted()
        assertEquals(
            "routes under the camera path",
            listOf(MsgrRoutes.CAMERA, MsgrRoutes.CAMERA_REVIEW).sorted(),
            underIt,
        )
    }
}
