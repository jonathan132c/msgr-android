package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.nav.cameraDestinations
import app.msgr.android.ui.nav.storiesDestinations
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

// MSGR-31.11-ANDROID: the production Stories + camera navigation graph without the shell around it, shared by the
// picker (AC3) and the navigation (AC4) suites. The photo picker is the registry stub of
// ConversationBackgroundRouteTest:
// every launch is recorded and answered with "cancelled", so no system UI is ever driven.

/** One committed destination: its route and the route beneath it on the back stack at that moment. */
data class RouteVisit(
    val route: String?,
    val previous: String?,
)

/** The system photo picker's stand-in: records each [PickVisualMediaRequest] and answers it at once with a cancel. */
class CancellingPhotoPicker : ActivityResultRegistryOwner {
    val requests = CopyOnWriteArrayList<Any?>()

    /** The recorded requests as [PickVisualMediaRequest]s (a launch of any other contract fails the test). */
    fun pickRequests(): List<PickVisualMediaRequest> = requests.map {
        it as? PickVisualMediaRequest ?: error("a launch that was not a PickVisualMediaRequest: $it")
    }

    override val activityResultRegistry: ActivityResultRegistry =
        object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                requests += input
                dispatchResult(requestCode, null)
            }
        }
}

/**
 * [storiesDestinations] and [cameraDestinations] in one NavHost starting on Stories, over msgr.db with Mara as the
 * story audience, the fake camera and [picker]. [visits] records every committed destination in order (a destination
 * that is left again within a frame is still seen, which polling the current route would miss).
 */
abstract class CameraStoriesGraphTest {
    protected val mara = Peer()
    protected val relay = ShareRelay(mara)
    protected val picker = CancellingPhotoPicker()
    protected val compose = createAndroidComposeRule<ComponentActivity>()
    protected val visits = CopyOnWriteArrayList<RouteVisit>()
    private val navigation = AtomicReference<NavHostController?>()

    private val audience =
        object : ExternalResource() {
            override fun before() {
                seedStoryAudience(mara)
            }
        }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshStoryFilesRule())
            .around(FreshAttachmentsRule())
            .around(FakeCameraRule())
            .around(audience)
            .around(compose)

    protected fun host() {
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                MsgrTheme {
                    val controller = rememberNavController()
                    SideEffect { navigation.set(controller) }
                    LaunchedEffect(controller) {
                        controller.currentBackStackEntryFlow.collect { entry ->
                            val previous = controller.previousBackStackEntry?.destination?.route
                            visits += RouteVisit(entry.destination.route, previous)
                        }
                    }
                    NavHost(controller, startDestination = MsgrRoutes.STORIES) {
                        storiesDestinations(controller)
                        cameraDestinations(controller)
                    }
                }
            }
        }
    }

    protected fun controller(): NavHostController = checkNotNull(navigation.get()) { "the NavHost has not composed" }

    protected fun route(): String? = compose.runOnIdle { controller().currentDestination?.route }

    protected fun awaitRoute(expected: String) = compose.waitUntil(ASYNC_TIMEOUT_MS) { route() == expected }

    /**
     * Waits for the Stories screen's New photo story button to be ENABLED and taps it once: while msgr.db opens,
     * StoriesRoute draws the header with its buttons disabled, and a tap there navigates nowhere.
     */
    protected fun tapNewPhotoStory() {
        val button = described("New photo story") and hasClickAction() and isEnabled()
        compose.awaitNode(button)
        compose.onNode(button).performClick()
    }
}
