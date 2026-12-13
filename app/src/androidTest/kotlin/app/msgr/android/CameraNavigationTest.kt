package app.msgr.android

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.nav.cameraDestinations
import app.msgr.android.ui.nav.cameraReviewRoute
import app.msgr.android.ui.nav.cameraRoute
import app.msgr.android.ui.nav.openConversation
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CameraDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * MSGR-31.21-ANDROID AC4 over the shell's production camera destinations ([cameraDestinations]) in a real NavHost, next
 * to a stub for each opener (the chat list, the `chats/{conversationId}` route the camera's own path must never be
 * mistaken for, Stories): exactly ONE camera route exists, and the chat list's, a conversation's and Stories' tokens
 * all open that same destination (same destination id, the token as its `destination` argument), pop back to whoever
 * opened it, and reach the same review — the edit toolbar and FLAG_SECURE are there for each — which has the sheet for
 * the chat list and Stories and the Send bar for a conversation. A token that does not parse closes the camera and
 * shows nothing, and a plain `chats/camera` is the chat list's. The shell's own openers are proven end to end by
 * CameraChatListEntryTest and CameraConversationSendFlowTest.
 */
@RunWith(AndroidJUnit4::class)
class CameraNavigationTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val navigation = AtomicReference<NavHostController?>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(FakeCameraRule())
            .around(compose)

    private fun host() {
        compose.setContent {
            MsgrTheme {
                val controller = rememberNavController()
                SideEffect { navigation.set(controller) }
                NavHost(controller, startDestination = MsgrRoutes.CHATS) {
                    composable(MsgrRoutes.CHATS) { Text("opener chats", Modifier.testTag(OPENER)) }
                    composable(MsgrRoutes.CONVERSATION) { Text("opener conversation", Modifier.testTag(OPENER)) }
                    composable(MsgrRoutes.STORIES) { Text("opener stories", Modifier.testTag(OPENER)) }
                    cameraDestinations(controller)
                }
            }
        }
        compose.awaitNode(hasTestTag(OPENER))
    }

    private fun controller(): NavHostController = checkNotNull(navigation.get()) { "the NavHost has not composed" }

    private fun route(): String? = compose.runOnIdle { controller().currentDestination?.route }

    private fun argument(): String? {
        val entry = compose.runOnIdle { controller().currentBackStackEntry }
        return entry?.arguments?.getString(CameraDestination.ARG)
    }

    private fun awaitRoute(expected: String) = compose.waitUntil(ASYNC_TIMEOUT_MS) { route() == expected }

    private fun go(block: NavHostController.() -> Unit) = compose.runOnUiThread { controller().block() }

    private fun secure(): Boolean {
        var set = false
        compose.runOnUiThread {
            set = (compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        }
        return set
    }

    @Test
    fun thereIsExactlyOneCameraRouteAndTheReviewIsTheOnlyOtherRouteUnderIt() {
        host()

        val routes = compose.runOnIdle { controller().graph.mapNotNull { it.route } }

        val camera = routes.filter { it.substringBefore('?') == "chats/camera" }
        assertEquals("camera routes in $routes", listOf(MsgrRoutes.CAMERA), camera)
        // NavGraph iterates its destinations by hashed id, not declaration order: compare sorted.
        val underIt = routes.filter { it.startsWith("chats/camera") }.sorted()
        val expected = listOf(MsgrRoutes.CAMERA, MsgrRoutes.CAMERA_REVIEW).sorted()
        assertEquals("routes under the camera path", expected, underIt)
    }

    @Test
    fun theChatListAConversationAndStoriesOpenTheSameDestinationWithTheirOwnToken() {
        host()
        val ids = mutableListOf<Int>()
        val entries =
            listOf(
                Opener(CameraDestination.ChatList, MsgrRoutes.CHATS) {},
                Opener(CameraDestination.Conversation(CONVERSATION_ID), MsgrRoutes.CONVERSATION) {
                    openConversation(CONVERSATION_ID)
                },
                Opener(CameraDestination.Stories, MsgrRoutes.STORIES) { navigate(MsgrRoutes.STORIES) },
            )

        entries.forEach { (destination, openerRoute, open) ->
            go(open)
            awaitRoute(openerRoute)

            go { navigate(cameraRoute(destination)) }
            awaitRoute(MsgrRoutes.CAMERA)
            ids += compose.runOnIdle { controller().currentDestination?.id ?: -1 }
            assertEquals("the argument of ${destination.token}", destination.token, argument())

            // What the review and the QR exits do: pop the camera inclusive, back to whoever opened it.
            go { popBackStack(MsgrRoutes.CAMERA, inclusive = true) }
            awaitRoute(openerRoute)
        }

        assertEquals("one destination for all three: $ids", 1, ids.toSet().size)
        assertTrue("a real destination id: $ids", ids.first() != -1)
    }

    @Test
    fun aPlainCameraPathIsTheChatListsAndAnUnreadableTokenClosesTheCameraWithNothingDrawn() {
        host()

        go { navigate("chats/camera") }
        awaitRoute(MsgrRoutes.CAMERA)
        assertEquals("the default argument", CameraDestination.ChatList.token, argument())
        go { popBackStack(MsgrRoutes.CAMERA, inclusive = true) }
        awaitRoute(MsgrRoutes.CHATS)

        go { navigate("chats/camera?destination=nonsense") }

        awaitRoute(MsgrRoutes.CHATS)
        compose.onAllNodes(hasTestTag(CameraTags.SCREEN)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(CameraTags.REVIEW)).assertCountEquals(0)
    }

    @Test
    fun theReviewOfEachEntryHasTheEditToolbarAndFlagSecureAndOnlyAConversationDropsTheSheet() {
        host()
        listOf(CameraDestination.ChatList, CameraDestination.Conversation(CONVERSATION_ID), CameraDestination.Stories)
            .forEach { destination ->
                go { navigate(cameraRoute(destination)) }
                compose.awaitNode(described("Take photo"))
                compose.onNode(described("Take photo")).performClick()
                compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))

                assertEquals("review route of ${destination.token}", MsgrRoutes.CAMERA_REVIEW, route())
                assertEquals("review argument", destination.token, argument())
                compose.onNode(hasTestTag(CameraTags.EDIT_TOOLBAR)).assertExists()
                assertTrue("review of ${destination.token}: FLAG_SECURE not set", secure())
                val sheet = compose.onAllNodes(hasTestTag(CameraTags.SEND_SHEET)).fetchSemanticsNodes().size
                val bar = compose.onAllNodes(hasTestTag(CameraTags.DIRECT_SEND_BAR)).fetchSemanticsNodes().size
                assertEquals("sheet of ${destination.token}", if (destination.sendsDirect) 0 else 1, sheet)
                assertEquals("bar of ${destination.token}", if (destination.sendsDirect) 1 else 0, bar)

                // Leave by the review's own Discard (a bare pop deletes nothing): it deletes the capture and pops the
                // camera inclusive, so the next entry starts with an empty capture cache.
                compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
                compose.awaitNode(hasText("Discard photo?"))
                compose.onNode(hasText("Discard")).performClick()
                awaitRoute(MsgrRoutes.CHATS)
                compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
            }
    }

    @Test
    fun theReviewRouteBuilderKeepsTheCaptureAndTheDestination() {
        host()
        go { navigate(cameraReviewRoute("cap-1", CameraDestination.Stories)) }

        awaitRoute(MsgrRoutes.CAMERA_REVIEW)

        assertEquals("destination", CameraDestination.Stories.token, argument())
        val entry = compose.runOnIdle { controller().currentBackStackEntry }
        assertEquals("capture", "cap-1", entry?.arguments?.getString(MsgrRoutes.CAPTURE_ARG))
    }

    /** A stand-in opener: the destination it names, the route it sits on, and how the test gets there. */
    private data class Opener(
        val destination: CameraDestination,
        val route: String,
        val open: NavHostController.() -> Unit,
    )

    private companion object {
        const val OPENER = "camera.nav.opener"
        const val CONVERSATION_ID = "mara"
    }
}
