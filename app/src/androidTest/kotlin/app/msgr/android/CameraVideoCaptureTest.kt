package app.msgr.android

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.FlashMode
import app.msgr.core.camera.Lens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.5-ANDROID AC1 (two taps in Video mode), AC3 (a Photo-mode hold) and AC5's flip half, through MainActivity
 * over the fake camera: each clip is written by the fake recorder into the temp file, sealed into the encrypted capture
 * store (ciphertext on disk, the clip's bytes decrypted back, no plaintext temp left) and opened in review. Every wait
 * is on the effect's own node or file, bounded by awaitNode's timeout.
 */
@RunWith(AndroidJUnit4::class)
class CameraVideoCaptureTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(compose)

    @Test
    fun twoTapsInVideoModeRecordOneClipAndOpenItInReview() {
        openVideoMode()

        compose.onNode(described("Start recording")).performClick()
        compose.awaitNode(described("Stop recording"))
        compose.awaitNode(hasTestTag(CameraTags.RECORDING_TIMER))
        compose.onNode(hasTestTag(CameraTags.HINT)).assertTextEquals("Tap to stop. Up to 1 minute.")
        compose.onNode(described("Stop recording")).performClick()

        assertClipInReview()
        assertEquals("recordings started (audio flags)", listOf(true), camera.session.recordings)
    }

    @Test
    fun holdingTheShutterInPhotoModeRecordsAClipAndOpensItInReview() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))

        compose.onNode(described("Take photo")).performTouchInput { longClick() }

        assertClipInReview()
        assertEquals("recordings started", 1, camera.session.recordings.size)
        assertEquals("photos taken", emptyList<FlashMode>(), camera.session.flashes)
    }

    @Test
    fun aShortTapInPhotoModeTakesAPhotoAndRecordsNothing() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))

        compose.onNode(described("Take photo")).performClick()

        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        assertEquals("recordings", emptyList<Boolean>(), camera.session.recordings)
    }

    @Test
    fun flippingMidRecordingKeepsOneRecordingAndOneOutputFile() {
        openVideoMode()
        compose.onNode(described("Start recording")).performClick()
        compose.awaitNode(described("Stop recording"))

        compose.onNode(described("Switch to front camera")).performClick()
        compose.awaitNode(described("Switch to rear camera"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { camera.session.binds.lastOrNull() == Lens.FRONT }
        compose.awaitNode(described("Stop recording"))
        assertEquals("finalized at the flip", 0, camera.session.finalized.size)
        compose.onNode(described("Stop recording")).performClick()

        assertClipInReview()
        assertEquals("recordings started", 1, camera.session.recordings.size)
        assertEquals("output files finalized", 1, camera.session.finalized.size)
    }

    @Test
    fun videoModeWithFlashOnAsksForTheTorch() {
        openVideoMode()
        compose.onNode(described("Flash Auto (tap to change)")).performClick()
        compose.awaitNode(described("Flash On (tap to change)"))

        compose.onNode(described("Start recording")).performClick()
        compose.awaitNode(described("Stop recording"))

        assertEquals("torch asked", listOf(true), camera.session.torches)
    }

    private fun openVideoMode() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Video"))
        compose.onNode(described("Video")).performClick()
        compose.awaitNode(described("Start recording"))
        compose.onNode(hasTestTag(CameraTags.HINT)).assertTextEquals("Tap to record")
    }

    /** The review shows the clip, which is ciphertext on disk that decrypts to the recorder's bytes; no temp is left. */
    private fun assertClipInReview() {
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_VIDEO))
        val files = captureFiles()
        assertEquals("encrypted captures on disk: ${files.map { it.name }}", 1, files.size)
        val file = files.single()
        assertTrue("a video capture: ${file.name}", file.name.endsWith(CaptureStore.VIDEO_SUFFIX))
        assertTrue("the capture file holds ciphertext", !file.readBytes().contentEquals(fakeVideoClip))
        val id = file.name.removeSuffix(CaptureStore.VIDEO_SUFFIX)
        val stored = CaptureStore(targetContext()).openVideo(id).use { it.readBytes() }
        assertTrue("decrypted clip equals the recorder's bytes", stored.contentEquals(fakeVideoClip))
        assertEquals("plaintext temp files left", emptyList<String>(), recordTempDir().list().orEmpty().toList())
    }
}
