package app.msgr.android

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.StoryVideoProbe
import app.msgr.android.attachments.StoryVideoSample
import app.msgr.android.messaging.StoryFiles
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Actual AVC/AAC decoder and audio-renderer events, independent of Compose's text/photo clock. */
@RunWith(AndroidJUnit4::class)
class StoryVideoPlaybackTest : StoryViewerDeviceTest() {
    private val events = CopyOnWriteArrayList<StoryVideoSample>()

    @After
    fun removeVideoObserver() {
        StoryVideoProbe.onEvent = null
    }

    @Test
    fun encryptedVideoRendersWithSoundAndAdvancesAtNaturalEndBeforeFiveSeconds() {
        val plain = StoryVideoFixture.mp4()
        val sealed = SealedAttachment.of(plain, "story-tone", contentType = "video/mp4")
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val stories = viewerStories(now).drop(1).mapIndexed { index, story ->
            if (index == 0) story.copy(text = null, attachment = sealed.pointer, caption = "Tone") else story
        }
        StoryVideoProbe.onEvent = { events += it }
        show(stories, http = server, blobs = server)
        awaitEvents("ready", "frame", "audio")
        compose.onNode(hasContentDescription("Video, Tone")).assertExists()
        assertTrue("audio muted", events.first { it.event == "audio" }.volume > 0f)
        val beforePause = events.size
        compose.onNode(hasContentDescription("Pause")).performClick()
        step(32)
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            events.drop(beforePause).any { it.event == "paused" }
        }
        step(64)
        val identity = frame.get()?.identity
        val progress = frame.get()?.progress
        step(3000)
        assertEquals("paused video selection", identity, frame.get()?.identity)
        assertEquals("paused video progress", progress, frame.get()?.progress)
        compose.onNode(hasContentDescription("Play")).performClick()
        awaitEvents("ended", "released")
        compose.onNode(hasContentDescription("Third")).assertExists()
        val ended = events.single { it.event == "ended" }
        assertTrue("video duration not read", ended.duration in 1000L..3000L)
        assertTrue("ended before duration", ended.position >= ended.duration - 100)
        assertFalse("video plaintext stored", StoryFiles.fileFor(targetContext(), stories.first()).readBytes().containsSequence(plain))
    }

    @Test
    fun reducedMotionSuppressesVideoEndAdvancementAndExplicitCloseReleases() {
        scale.set("0")
        val sealed = SealedAttachment.of(StoryVideoFixture.mp4(), "story-reduced", contentType = "video/mp4")
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val story = viewerStories(now)[1].copy(text = null, attachment = sealed.pointer)
        StoryVideoProbe.onEvent = { events += it }
        show(listOf(story), http = server, blobs = server)
        awaitEvents("ready", "frame", "audio", "ended")
        val identity = frame.get()?.identity
        step(10_000)
        assertEquals("reduced video selection", identity, frame.get()?.identity)
        assertEquals("reduced video half fill", 0.5f, frame.get()?.progress)
        assertEquals("natural end advanced reduced-motion story", 0, closed.get())
        compose.onNode(hasContentDescription("Close")).performClick()
        step(32)
        awaitEvents("released")
        assertEquals("explicit close", 1, closed.get())
        assertEquals("explicit close synthesized another natural end", 1, events.count { it.event == "ended" })
    }

    @Test
    fun backgroundingAndEarlyCloseReleaseWithoutProducingNaturalCompletion() {
        val owner = StoryViewerLifecycle()
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val sealed = SealedAttachment.of(StoryVideoFixture.mp4(), "story-stop", contentType = "video/mp4")
        val server = FakeAttachmentServer().also { it.objects[sealed.pointer.attachmentId] = sealed.ciphertext }
        val story = viewerStories(now)[1].copy(text = null, attachment = sealed.pointer)
        StoryVideoProbe.onEvent = { events += it }
        show(listOf(story), http = server, blobs = server, lifecycle = owner.lifecycle)
        awaitEvents("ready", "frame")
        compose.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        awaitEvents("released")
        assertTrue("backgrounding synthesized an end", events.none { it.event == "ended" })
        assertEquals("backgrounding advanced viewer", 0, closed.get())
        compose.onNode(hasContentDescription("Close")).performClick()
        step(32)
        assertEquals("explicit close", 1, closed.get())
        assertTrue("explicit close synthesized an end", events.none { it.event == "ended" })
    }

    private fun awaitEvents(vararg names: String) {
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            names.all { name -> events.any { it.event == name } }
        }
    }
}
