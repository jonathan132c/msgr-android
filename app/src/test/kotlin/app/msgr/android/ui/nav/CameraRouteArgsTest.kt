package app.msgr.android.ui.nav

import android.net.Uri
import app.msgr.core.camera.CameraDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * MSGR-31.21-ANDROID: the one camera route's builders. Every destination's route starts with the camera's path (so the
 * pattern-string pops and the full-screen sets still match it) and carries its token in the `destination` query
 * argument, encoded, decoding back to the same destination — a conversation id holding ':' or '/' included.
 */
@RunWith(RobolectricTestRunner::class)
class CameraRouteArgsTest {
    private val destinations =
        listOf(
            CameraDestination.ChatList,
            CameraDestination.Stories,
            CameraDestination.Conversation("6f000000-0000-4000-8000-000000000001"),
            CameraDestination.Conversation("a:b/c d?e&f=g"),
        )

    private fun argument(route: String): String? = Uri.parse("app://x/$route").getQueryParameter(CameraDestination.ARG)

    @Test
    fun `every camera route starts with the camera path and decodes back to its destination`() {
        destinations.forEach { destination ->
            val route = cameraRoute(destination)

            assertTrue("path of $route", route.startsWith("chats/camera?"))
            assertEquals("round trip of ${destination.token}", destination, CameraDestination.parse(argument(route)))
        }
    }

    @Test
    fun `every review route keeps the review path, the capture id and the destination`() {
        destinations.forEach { destination ->
            val route = cameraReviewRoute("cap:1/x", destination)

            assertTrue("path of $route", route.startsWith("chats/camera/review/cap%3A1%2Fx?"))
            assertEquals(destination, CameraDestination.parse(argument(route)))
        }
    }

    @Test
    fun `the route patterns declare the destination argument and the builders are their literal prefixes`() {
        assertEquals("chats/camera?destination={destination}", MsgrRoutes.CAMERA)
        assertEquals("chats/camera/review/{captureId}?destination={destination}", MsgrRoutes.CAMERA_REVIEW)
        assertNull("a plain route names no destination: the argument's default applies", argument("chats/camera"))
    }
}
