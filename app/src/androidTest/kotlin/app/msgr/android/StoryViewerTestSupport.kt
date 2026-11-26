package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.stories.StoryReplySends
import app.msgr.android.ui.stories.StoryViewerFrame
import app.msgr.android.ui.stories.StoryViewerProbe
import app.msgr.android.ui.stories.StoryViewerRoute
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.registration.HttpTransport
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

const val VIEWER_MARA = "00000000-0000-4000-8000-0000000000b2"
const val VIEWER_CHAT = "conversation-id-different-from-mara-aci"
const val VIEWER_GROUP = "tenants-union"
const val TOMATOES = "First tomatoes of the year. Bring a bag Saturday."

/** All three stories have the same whole-hour age, but distinct ordered identities. */
fun viewerStories(now: Long): List<StoredStory> = listOf("First", TOMATOES, "Third").mapIndexed { index, body ->
    StoredStory(
        authorAci = VIEWER_MARA,
        timestamp = now - 2 * HOUR_MS - (3 - index) * 1000L,
        text = StoryText(body, "#3E6B14", StoryFont.Display),
        receivedAt = now,
        viewed = index == 0,
    )
}

fun seedViewer(stories: List<StoredStory>) {
    seedConversations(
        ConversationRow(id = VIEWER_CHAT, kind = ConversationKind.Direct, title = "Mara Okafor", peerAci = VIEWER_MARA),
        ConversationRow(id = VIEWER_GROUP, kind = ConversationKind.Group, title = "Tenants Union"),
    )
    runBlocking {
        withContext(MsgrDb.dispatcher) {
            val db = MsgrDb.get(targetContext())
            db.privacy.setStories(true)
            db.privacy.setBlockScreenshots(false)
            stories.forEach { check(db.stories.insert(it)) { "fixture story refused" } }
        }
    }
}

fun storedViewerStories(): List<StoredStory> = runBlocking {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).stories.all() }
}

/** Real DAO, production route, controlled frames and named observation signals. No elapsed-wall-time sleeps. */
abstract class StoryViewerDeviceTest {
    protected val compose = createAndroidComposeRule<ComponentActivity>()
    protected val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule())
        .around(SeededCredentialsRule()).around(FreshSettingsRule()).around(FreshStoryFilesRule()).around(scale).around(compose)

    protected val now = System.currentTimeMillis()
    protected val frame = AtomicReference<StoryViewerFrame?>()
    protected val bars = AtomicReference<List<Rect>>(emptyList())

    /** The story Text's own last layout: proof the body is drawn, since the stage's semantics replace its node. */
    protected val textLayout = AtomicReference<TextLayoutResult?>()
    protected val closed = AtomicInteger()
    protected val chat = AtomicReference<String?>()

    @Before
    fun holdClockAndObserveViewer() {
        scale.set("1")
        StoryExpiryRunner.clock = { now }
        compose.mainClock.autoAdvance = false
        StoryViewerProbe.onFrame = { frame.set(it) }
        StoryViewerProbe.onBars = { bars.set(it) }
        StoryViewerProbe.onTextLayout = { _, layout -> textLayout.set(layout) }
    }

    @After
    fun restoreViewerSeams() {
        StoryViewerProbe.onFrame = null
        StoryViewerProbe.onBars = null
        StoryViewerProbe.onTextLayout = null
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    protected fun show(
        stories: List<StoredStory> = viewerStories(now),
        clock: () -> Long = { now },
        http: HttpTransport = MsgrHttp,
        blobs: BlobTransport = MsgrBlobs(),
        rowId: String = VIEWER_MARA,
        lifecycle: Lifecycle? = null,
        sends: StoryReplySends = StoryReplySends.Production,
    ) {
        seedViewer(stories)
        compose.setContent {
            MsgrTheme {
                StoryViewerRoute(
                    rowId,
                    lifecycle ?: LocalLifecycleOwner.current.lifecycle,
                    onClose = { closed.incrementAndGet() },
                    onGoToChat = { chat.set(it) },
                    clock = clock,
                    http = http,
                    blobs = blobs,
                    sends = sends,
                )
            }
        }
        awaitStarted()
    }

    /** Advances frames only until the production route reports that its selected story's clock started. */
    protected fun awaitStarted() {
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            frame.get()?.started == true
        }
    }

    protected fun step(milliseconds: Long) {
        compose.mainClock.advanceTimeBy(milliseconds)
        compose.runOnIdle { }
    }

    protected fun stage() = compose.onNode(hasTestTag(app.msgr.android.ui.stories.StoryViewerTags.STAGE))
}

/** Runs outside the Compose rule, so all viewer-owned media work is disposed before files are removed. */
class FreshStoryFilesRule : ExternalResource() {
    override fun before() = clear()

    override fun after() = clear()

    private fun clear() {
        app.msgr.android.messaging.StoryFiles.dir(targetContext()).deleteRecursively()
        java.io.File(targetContext().cacheDir, "story-download").deleteRecursively()
    }
}

/** A lifecycle source controlled on Compose's UI thread, independent of the held frame clock. */
class StoryViewerLifecycle : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
}
