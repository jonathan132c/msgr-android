package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.stories.StoryViewerRoute
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class StoryViewerMediaTest : StoryViewerDeviceTest() {
    @Test
    fun corruptPhotoRunsThroughRealDownloaderShowsFailureAndMovesOnAfterFiveSeconds() {
        val sealed = SealedAttachment.of(testAsset(GPS_TAGGED_ASSET), "story-corrupt")
        val corrupt = sealed.ciphertext.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = corrupt }
        val stories = viewerStories(now).drop(1).mapIndexed { index, story ->
            if (index == 0) story.copy(text = null, attachment = sealed.pointer) else story
        }
        show(stories, http = server, blobs = server)
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(hasContentDescription("Couldn't load this story")).fetchSemanticsNodes().isNotEmpty()
        }
        val failed = frame.get()?.identity
        step(4800)
        assertEquals("failure advanced before five seconds", failed, frame.get()?.identity)
        step(300)
        compose.onNode(hasContentDescription("Third")).assertExists()
    }

    /**
     * MSGR-11.184-ANDROID: while the download is held in flight the stage reads "Loading story" (never "Photo"); once
     * the transport answers with a missing object it is the separate failure, so loading never masks a failure.
     */
    @Test
    fun aDownloadInFlightIsDescribedAsLoadingAndItsFailureAsFailed() {
        val sealed = SealedAttachment.of(testAsset(GPS_TAGGED_ASSET), "story-held")
        val server = FakeAttachmentServer() // No object: the held request ends as a 404, a transport failure.
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val held = object : HttpTransport {
            override fun execute(request: HttpRequest): HttpResponse {
                entered.countDown()
                check(release.await(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS)) { "held download never released" }
                return server.execute(request)
            }
        }
        val stories = viewerStories(now).drop(1).mapIndexed { index, story ->
            if (index == 0) story.copy(text = null, attachment = sealed.pointer, caption = "Garden") else story
        }
        try {
            show(stories, http = held, blobs = server)
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose.mainClock.advanceTimeByFrame()
                entered.count == 0L
            }
            step(32)
            compose.onNode(hasContentDescription("Loading story, Garden")).assertExists()
            compose.onNode(hasContentDescription("Photo, Garden")).assertDoesNotExist()
            compose.onNode(hasContentDescription("Couldn't load this story, Garden")).assertDoesNotExist()
        } finally {
            release.countDown()
        }
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(hasContentDescription("Couldn't load this story, Garden")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasContentDescription("Loading story, Garden")).assertDoesNotExist()
    }

    @Test
    fun aVerifiedPhotoIsDescribedWithItsCaptionAndUsesFiveSecondPlayback() {
        val sealed = SealedAttachment.of(testAsset(GPS_TAGGED_ASSET), "story-photo")
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val stories = viewerStories(now).drop(1).mapIndexed { index, story ->
            if (index == 0) story.copy(text = null, attachment = sealed.pointer, caption = "Garden") else story
        }
        show(stories, http = server, blobs = server)
        // The stage describes the pointer's media while loading; progress > 0 proves actual decode completed.
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            (frame.get()?.progress ?: 0f) > 0f
        }
        compose.onNode(hasContentDescription("Photo, Garden")).assertExists()
        val photo = frame.get()?.identity
        // Bracket the 5 s boundary like the failure case: the probe can report the first progress write in the same
        // frame, so an exact 5,000 ms step leaves the advance's recomposition one frame past the step.
        step(4800)
        assertEquals("photo advanced before five seconds", photo, frame.get()?.identity)
        step(300)
        compose.onNode(hasContentDescription("Third")).assertExists()
    }

    @Test
    fun linkRequiresHostConfirmationAndCancelMakesNoUriCallOrStoryNavigation() {
        val url = "https://example.org/garden?q=tomatoes#plot14"
        val opened = CopyOnWriteArrayList<String>()
        val recorder = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        val stories = viewerStories(now).mapIndexed { index, story -> if (index == 1) story.copy(linkUrl = url) else story }
        seedViewer(stories)
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides recorder) {
                MsgrTheme {
                    StoryViewerRoute(
                        VIEWER_MARA,
                        LocalLifecycleOwner.current.lifecycle,
                        onClose = {},
                        onGoToChat = {},
                        clock = { now },
                    )
                }
            }
        }
        awaitStarted()
        val identity = frame.get()?.identity
        compose.onNode(hasTestTag(StoryViewerTags.LINK)).performClick()
        step(32)
        compose.onNode(hasText("Open example.org?")).assertExists()
        assertEquals("URI opened before confirmation", emptyList<String>(), opened.toList())
        compose.onNode(hasText("Cancel")).performClick()
        step(32)
        assertEquals("cancel opened URI", emptyList<String>(), opened.toList())
        assertEquals("link click navigated story", identity, frame.get()?.identity)
        compose.onNode(hasTestTag(StoryViewerTags.LINK)).performClick()
        step(32)
        compose.onNode(hasText("Open")).performClick()
        step(32)
        assertEquals("original allowed URL", listOf(url), opened.toList())
    }
}
