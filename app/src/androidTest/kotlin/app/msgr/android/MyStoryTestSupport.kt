package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.messaging.StoryMediaInput
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.nav.storiesDestinations
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// MSGR-23.18-ANDROID: the shared fixtures of the My story cell tests. Stories are posted through the production
// StoryPublishing (an accepted direct chat over ShareRelay), never inserted by hand, so the cell is read the way a
// real post leaves msgr.db (own rows, viewed = true).

/** The two captures an account posts, one after the other: the older is red, the newest blue. */
val STORY_RED: Int = Color.rgb(200, 30, 30)
val STORY_BLUE: Int = Color.rgb(30, 60, 200)

/** What a re-encoded solid JPEG may drift by per channel. */
const val STORY_JPEG_SLACK = 24

/** A solid-colour [rgb] JPEG, big enough that the sanitizer re-encodes it like a camera photo. */
fun solidJpeg(rgb: Int): ByteArray {
    val bitmap = Bitmap.createBitmap(PHOTO_WIDTH, PHOTO_HEIGHT, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(rgb)
    val bytes = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, PHOTO_QUALITY, bytes)
    bitmap.recycle()
    return bytes.toByteArray()
}

/** Posts one [rgb] photo story through the production publishing path; each post must be accepted. */
fun postOwnPhoto(rgb: Int) = runBlocking {
    val app = targetContext()
    val publishing = checkNotNull(Messaging.get(app)?.storyPublishing) { "no messaging runtime" }
    val captures = CaptureStore(app)
    val id = captures.newId()
    try {
        captures.open(id).use { it.write(solidJpeg(rgb)) }
        assertTrue("the post was refused", publishing.post(StoryMediaInput.Capture(id)))
    } finally {
        captures.delete(id)
    }
}

/** This account's stored stories, oldest first. */
fun ownStories(): List<StoredStory> = runBlocking {
    val app = targetContext()
    val own = checkNotNull(DeviceCredentialStore.get(app).load()).aci
    withContext(MsgrDb.dispatcher) {
        MsgrDb.get(app).stories.all().filter { it.authorAci == own }.sortedBy { it.timestamp }
    }
}

/** The accepted direct conversation a story is posted to. */
fun seedStoryAudience(peer: Peer) = runBlocking {
    MsgrDb.get(targetContext()).conversations.upsert(ConversationFixture.conversation().copy(peerAci = peer.aci))
}

/** [expected] within [slack] on each colour channel of [actual]. */
fun channelsNear(
    actual: Int,
    expected: Int,
    slack: Int = STORY_JPEG_SLACK,
): Boolean = abs(Color.red(actual) - Color.red(expected)) <= slack &&
    abs(Color.green(actual) - Color.green(expected)) <= slack &&
    abs(Color.blue(actual) - Color.blue(expected)) <= slack

/** The pixel [radiusPx] from ([cx], [cy]) at [degrees] (0 = right, clockwise on screen), clamped into the bitmap. */
fun Bitmap.at(
    cx: Float,
    cy: Float,
    radiusPx: Float,
    degrees: Int,
): Int {
    val radians = Math.toRadians(degrees.toDouble())
    val x = (cx + radiusPx * cos(radians)).roundToInt().coerceIn(0, width - 1)
    val y = (cy + radiusPx * sin(radians)).roundToInt().coerceIn(0, height - 1)
    return getPixel(x, y)
}

/** The eight compass points (0, 45, ... 315 degrees) a circle passes through and a rounded square misses at 45. */
val COMPASS: List<Int> = (0 until COMPASS_POINTS).map { it * COMPASS_STEP }

fun SemanticsNodeInteraction.bitmap(): Bitmap = captureToImage().asAndroidBitmap()

/**
 * The system photo picker's stand-in (ConversationBackgroundRouteTest's pattern): records each launch and answers it at
 * once with a solid photo in the app's cache, as a picked one, so the composer stays open instead of closing on a
 * cancelled pick.
 */
class MyStoryPhotoPicker : ActivityResultRegistryOwner {
    val requests = CopyOnWriteArrayList<Any?>()

    override val activityResultRegistry: ActivityResultRegistry =
        object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                requests += input
                val file = File(targetContext().cacheDir, "my-story-pick.jpg")
                file.writeBytes(solidJpeg(STORY_RED))
                dispatchResult(requestCode, Uri.fromFile(file))
            }
        }
}

/**
 * The production Stories graph ([storiesDestinations], the real StoriesRoute over the real msgr.db) hosted in a
 * ComponentActivity under [picker]: tapping the card reaches the real composer route, and the viewer route is the real
 * one, with no shell around it. Posted fixtures come from [postOwnPhoto], so the relay rules are part of the chain.
 */
abstract class MyStoryDeviceTest {
    protected val peer = Peer()
    protected val relay = ShareRelay(peer)
    protected val picker = MyStoryPhotoPicker()
    protected val compose = createAndroidComposeRule<ComponentActivity>()
    private val navigation = AtomicReference<NavHostController?>()
    private val palette = AtomicReference<MsgrPalette?>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule())
        .around(SeededCredentialsRule())
        .around(relay.mailbox)
        .around(FreshSettingsRule())
        .around(FreshStoryFilesRule())
        .around(FreshAttachmentsRule())
        .around(compose)

    @After
    fun restoreStoryClock() {
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    protected fun host() {
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                MsgrTheme {
                    val colors = MsgrColors.current
                    SideEffect { palette.set(colors) }
                    val controller = rememberNavController()
                    SideEffect { navigation.set(controller) }
                    NavHost(controller, startDestination = MsgrRoutes.STORIES) { storiesDestinations(controller) }
                }
            }
        }
    }

    protected fun accent(): Int = checkNotNull(palette.get()) { "the theme has not composed" }.accent.toArgb()

    protected fun route(): String? = compose.runOnIdle { navigation.get()?.currentDestination?.route }

    protected fun awaitRoute(expected: String) = compose.waitUntil(ASYNC_TIMEOUT_MS) { route() == expected }

    /** The New story route's `tab` argument on the current destination (MSGR-23.8-ANDROID). */
    protected fun composeTab(): String? = compose.runOnIdle {
        navigation.get()?.currentBackStackEntry?.arguments?.getString(MsgrRoutes.STORY_COMPOSE_TAB_ARG)
    }

    protected fun card() = compose.onNode(hasTestTag(StoriesTags.MY_STORY), useUnmergedTree = true)

    protected fun image() = compose.onNode(hasTestTag(StoriesTags.MY_STORY_IMAGE), useUnmergedTree = true)

    protected fun plus() = compose.onNode(hasTestTag(StoriesTags.MY_STORY_PLUS), useUnmergedTree = true)

    protected fun imageExists(): Boolean = compose.onAllNodes(
        hasTestTag(StoriesTags.MY_STORY_IMAGE),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    protected fun plusExists(): Boolean = compose.onAllNodes(
        hasTestTag(StoriesTags.MY_STORY_PLUS),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

    protected fun density(): Float = targetContext().resources.displayMetrics.density

    /** The 8 compass samples on the ring's mid-line, [radiusDp] from [cx], [cy] (px) of [bitmap]. */
    protected fun ringSamples(
        bitmap: Bitmap,
        cx: Float,
        cy: Float,
        radiusDp: Float,
    ): List<Int> = COMPASS.map { bitmap.at(cx, cy, radiusDp * density(), it) }

    protected fun assertOwnStoryCount(count: Int) = assertEquals("own stories in msgr.db", count, ownStories().size)
}

private const val PHOTO_WIDTH = 1200
private const val PHOTO_HEIGHT = 900
private const val PHOTO_QUALITY = 95
private const val COMPASS_POINTS = 8
private const val COMPASS_STEP = 45
