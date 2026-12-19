package app.msgr.android

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.nav.cameraDestinations
import app.msgr.android.ui.nav.storiesDestinations
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryComposeTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.content.Content
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.rules.RuleChain
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

// MSGR-23.8-ANDROID: the shared fixtures of the New story tests. The production Stories graph (the real StoriesRoute and
// StoryComposeRoute over the real msgr.db and StoryPublishing) is hosted in a ComponentActivity under a stand-in photo
// picker, with a TLS relay that answers every peer's key bundle and records exactly what the app put on the wire.

/** The relay a New story post goes through: [peers]' key bundles, PUT /v1/messages/{aci}, and the attachment store. */
class StoryComposeRelay(
    val peers: List<Peer>,
) {
    /** The rule to chain: the TLS relay itself, routing to this relay's handlers. */
    val mailbox = MailboxServer(::route)

    /** "METHOD path" of every request routed here, in arrival order. */
    val requests = CopyOnWriteArrayList<String>()

    /** The object store: blob id to the ciphertext PUT there. */
    val blobs = ConcurrentHashMap<String, ByteArray>()

    private val submitted = ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()
    private val openedCount = ConcurrentHashMap<String, Int>()

    /** While true a PUT /v1/messages/{aci} answers 500 and is not kept (the post's failure boundary). */
    @Volatile
    var failMessagePut = false

    /** The accounts that were sent a message, in the order the app first addressed them. */
    fun addressed(): List<String> = submitted.filterValues { it.isNotEmpty() }.keys.toList()

    /** Every PUT body sent to [peer], oldest first. */
    fun bodiesTo(peer: Peer): List<String> = submitted[peer.aci].orEmpty().toList()

    /** The envelope types of every item the app PUT to [peer]. */
    fun envelopeTypes(peer: Peer): List<String> = bodiesTo(peer).flatMap { body ->
        val items = JSONObject(body).getJSONArray("messages")
        (0 until items.length()).map { items.getJSONObject(it).getString("type") }
    }

    /** What [peer] decrypts from the app's PUTs so far, opening each new body once in order (a ratchet is one way). */
    @Synchronized
    fun opened(peer: Peer): List<Content> {
        val bodies = bodiesTo(peer)
        val from = openedCount[peer.aci] ?: 0
        val fresh = bodies.drop(from).flatMap { peer.open(it) }
        openedCount[peer.aci] = bodies.size
        opens.getOrPut(peer.aci) { CopyOnWriteArrayList() } += fresh
        return opens.getValue(peer.aci).toList()
    }

    private val opens = ConcurrentHashMap<String, CopyOnWriteArrayList<Content>>()

    private fun route(request: RecordedRequest): MockResponse? {
        val method = request.method
        val path = request.path.orEmpty()
        requests += "$method $path"
        val target = peers.firstOrNull { path == "/v1/messages/${it.aci}" }
        val keys = peers.firstOrNull { path.startsWith("/v1/keys/${it.aci}/") }
        return when {
            method == "GET" && keys != null -> json(keys.keysJson())
            method == "PUT" && target != null && failMessagePut -> MockResponse().setResponseCode(HTTP_SERVER_ERROR)
            method == "PUT" && target != null -> {
                submitted.getOrPut(target.aci) { CopyOnWriteArrayList() } += request.body.clone().readUtf8()
                json("{}")
            }
            method == "POST" && path == "/v1/attachments/upload-url" -> {
                val id = UUID.randomUUID().toString()
                val length = JSONObject(request.body.clone().readUtf8()).getLong("contentLength")
                json(
                    """{"attachmentId":"$id","uploadUrl":"${mailbox.url("$BLOBS$id")}",""" +
                        """"uploadHeaders":{"content-length":"$length"}}""",
                )
            }
            method == "PUT" && path.startsWith(BLOBS) -> {
                blobs[path.removePrefix(BLOBS)] = request.body.clone().readByteArray()
                MockResponse().setResponseCode(HTTP_OK)
            }
            method == "GET" && path.startsWith(BLOBS) ->
                blobs[path.removePrefix(BLOBS)]?.let { MockResponse().setBody(Buffer().write(it)) }
            else -> null
        }
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(HTTP_OK)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val BLOBS = "/blobs/"
        const val HTTP_OK = 200
        const val HTTP_SERVER_ERROR = 500
    }
}

/**
 * The system photo picker's stand-in (ConversationBackgroundRouteTest's pattern): records each request and answers it at
 * once with whatever [answer] gives for it — a Uri, or null for a cancelled pick.
 */
class StoryComposePicker(
    private val answer: (PickVisualMediaRequest) -> Uri?,
) : ActivityResultRegistryOwner {
    val requests = CopyOnWriteArrayList<PickVisualMediaRequest>()

    override val activityResultRegistry: ActivityResultRegistry =
        object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                val request = input as PickVisualMediaRequest
                requests += request
                dispatchResult(requestCode, answer(request))
            }
        }
}

/** A file under the app's cache holding [bytes], as a picked Uri. */
fun pickedFile(
    name: String,
    bytes: ByteArray,
): Uri {
    val file = File(targetContext().cacheDir, name)
    file.writeBytes(bytes)
    return Uri.fromFile(file)
}

/**
 * The production Stories graph ([storiesDestinations]) over the real msgr.db, hosted in a ComponentActivity under
 * [picker]; the New story screen is reached through the Stories tab's own controls. Mara, Jonas and Dad are the
 * peers a test may seed as chats.
 */
abstract class StoryComposeDeviceTest {
    protected val mara = Peer()
    protected val jonas = Peer()
    protected val dad = Peer()
    protected val relay = StoryComposeRelay(listOf(mara, jonas, dad))

    /** What the picker answers: a solid photo by default; tests replace it. */
    @Volatile
    protected var pick: (PickVisualMediaRequest) -> Uri? = { pickedFile("compose-pick.jpg", solidJpeg(STORY_RED)) }
    protected val picker = StoryComposePicker { pick(it) }
    protected val compose = createAndroidComposeRule<ComponentActivity>()
    private val navigation = AtomicReference<NavHostController?>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule())
        .around(SeededCredentialsRule())
        .around(relay.mailbox)
        .around(FreshSettingsRule())
        .around(FreshStoryFilesRule())
        .around(FreshAttachmentsRule())
        .around(FakeCameraRule())
        .around(compose)

    @After
    fun restoreStoryClock() {
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    /** Seeds [peer] as an accepted direct chat titled [title]. */
    protected fun seedChat(
        peer: Peer,
        title: String,
    ) = runBlocking {
        val row = ConversationFixture.conversation(id = "chat-${peer.aci}").copy(peerAci = peer.aci, title = title)
        MsgrDb.get(targetContext()).conversations.upsert(row)
    }

    protected fun host() {
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                MsgrTheme {
                    val controller = rememberNavController()
                    SideEffect { navigation.set(controller) }
                    NavHost(controller, startDestination = MsgrRoutes.STORIES) {
                        storiesDestinations(controller)
                        // MSGR-31.11-ANDROID: New photo story opens the camera, whose picker button hands off here.
                        cameraDestinations(controller)
                    }
                }
            }
        }
    }

    protected fun route(): String? = compose.runOnIdle { navigation.get()?.currentDestination?.route }

    /** Waits, bounded, for [expected]; a timeout names the route it stayed on and what the relay saw meanwhile. */
    protected fun awaitRoute(expected: String) {
        try {
            compose.waitUntil(ASYNC_TIMEOUT_MS) { route() == expected }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("still on ${route()}, not $expected; relay saw ${relay.requests}", e)
        }
    }

    /**
     * Waits, bounded, until the Stories tab has opened msgr.db: until then StoriesRoute draws the header with no
     * actions, so its New story controls exist but are disabled and a tap on them does nothing.
     */
    protected fun awaitStoriesReady() = compose.waitUntil(ASYNC_TIMEOUT_MS) {
        compose.onAllNodes(hasTestTag(StoriesTags.NEW_TEXT) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    }

    /**
     * Reaches the New story screen's Photo tab the way a user now does (MSGR-31.11-ANDROID): New photo story opens the
     * fake camera, and its photo picker button hands off to the composer, which asks [picker] for the photo at once.
     */
    protected fun openPhotoStoryThroughCamera() {
        compose.onNodeWithTag(StoriesTags.NEW_PHOTO).performClick()
        awaitRoute(MsgrRoutes.CAMERA)
        val pickerButton = described("Choose from your photos") and hasClickAction()
        compose.awaitNode(pickerButton)
        compose.onNode(pickerButton).performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
    }

    /**
     * Taps Post. It is the last row of the screen's scrolling column, so with two chats in Send to, a failure line or
     * the keyboard up it lies below the viewport, where a tap at its bounds lands on nothing: scroll it in first.
     */
    protected fun tapPost() {
        compose.onNodeWithTag(StoryComposeTags.POST).performScrollTo().performClick()
    }

    /** The `tab` argument of the current New story destination. */
    protected fun composeTab(): String? = compose.runOnIdle {
        navigation.get()?.currentBackStackEntry?.arguments?.getString(MsgrRoutes.STORY_COMPOSE_TAB_ARG)
    }
}
