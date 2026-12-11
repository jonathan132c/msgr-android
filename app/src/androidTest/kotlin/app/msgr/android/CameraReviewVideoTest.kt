package app.msgr.android

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.ui.camera.CameraReviewVideo
import app.msgr.android.ui.camera.CameraSendVideoProbe
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.CameraVideoSample
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-31.19-ANDROID AC7's video half: a captured clip on the review screen plays MUTED and in a LOOP. The production
 * [CameraReviewVideo] plays a real AVC/AAC capture sealed in the capture store ([StoryVideoFixture], 1.5 s with a tone);
 * [CameraSendVideoProbe] reports the real ExoPlayer's state: every sample reads volume 0 and REPEAT_MODE_ONE, the clip
 * is seen playing, and it restarts itself at its end (an automatic position discontinuity, never an end state). Waits
 * are on the probe's own events, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraReviewVideoTest {
    private val scale = AnimatorScaleRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(scale).around(compose)

    private val samples = CopyOnWriteArrayList<CameraVideoSample>()

    @After
    fun clean() {
        CameraSendVideoProbe.onSample = null
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }

    @Test
    fun aCapturedClipPlaysMutedAndLoops() {
        // Motion on: the clip plays (with the system's animations off it stays on its first frame by design).
        scale.set("1")
        val store = CaptureStore(targetContext())
        val id = store.newId()
        CaptureStore.prepareVideoTemp(targetContext())
        store.videoTemp(id).writeBytes(StoryVideoFixture.mp4())
        store.sealVideo(id, store.videoTemp(id))
        CameraSendVideoProbe.onSample = { samples += it }

        compose.setContent { MsgrTheme { CameraReviewVideo(id, store) } }

        compose.onNodeWithTag(CameraTags.REVIEW_VIDEO).assertExists()
        compose.waitUntil(LOOP_TIMEOUT_MS) {
            samples.any { it.event == "frame" } &&
                samples.any { it.isPlaying } &&
                samples.count { it.event == CameraVideoSample.LOOP } >= 2
        }
        assertTrue("no sample at all", samples.isNotEmpty())
        samples.forEach { sample ->
            assertEquals("volume at ${sample.event}", 0f, sample.volume)
            assertEquals("repeat mode at ${sample.event}", Player.REPEAT_MODE_ONE, sample.repeatMode)
            assertTrue("the clip ended at ${sample.event}", sample.playbackState != Player.STATE_ENDED)
        }
    }

    private companion object {
        /** Two loops of the 1.5 s clip plus its decrypt, prepare and first frame on a loaded emulator. */
        const val LOOP_TIMEOUT_MS = 20_000L
    }
}
