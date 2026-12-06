package app.msgr.android

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.FlashMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.3-ANDROID AC4: a shutter tap in Photo mode opens the review holding the captured image. The fake camera
 * writes a solid red fixture JPEG; the file's existence (the write) and the drawn pixel (the decrypt and decode) are
 * asserted apart, so a write failure and a read failure are told apart.
 */
@RunWith(AndroidJUnit4::class)
class CameraCaptureTest {
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshSettingsRule()).around(camera).around(compose)

    @Test
    fun shutterOpensTheReviewHoldingTheCapturedImage() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))

        compose.onNode(described("Take photo")).performClick()

        compose.awaitNode(hasTestTag(CameraTags.REVIEW))
        val files = captureFiles()
        assertEquals("encrypted captures on disk", 1, files.size)
        val raw = files.single().readBytes()
        assertTrue("the capture file holds ciphertext, not the JPEG", !raw.contentEquals(fixtureJpeg()))
        // The bytes the store decrypts are the fixture's, byte for byte.
        val stored = CaptureStore(targetContext()).read(files.single().name)
        assertTrue("decrypted capture equals the camera's JPEG", stored.contentEquals(fixtureJpeg()))
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        compose.onNode(described("Your photo")).assertExists()
        val pixels = compose.onNode(hasTestTag(CameraTags.REVIEW_IMAGE)).captureToImage().toPixelMap()
        val centre = pixels[pixels.width / 2, pixels.height / 2]
        assertTrue("centre pixel is the fixture's red, got $centre", centre.red > RED_MIN && centre.green < OTHER_MAX)
        assertEquals("flash asked of the camera", listOf(FlashMode.AUTO), camera.session.flashes)
    }

    @Test
    fun aFailedCaptureStaysOnTheCameraWithAMessageAndNoFile() {
        val failing = FakeCameraSession(failCapture = true)
        installFakeCamera(failing)
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))

        compose.onNode(described("Take photo")).performClick()

        compose.awaitNode(hasTestTag(CameraTags.CAPTURE_FAILED))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        compose.awaitNoNode(hasTestTag(CameraTags.REVIEW))
    }

    @Test
    fun frontFlashAutoInLowLightTakesThePhotoUnderADrawnWhiteScreen() {
        val dark = FakeCameraSession(lowLight = true)
        installFakeCamera(dark)
        frontPhoto()

        compose.awaitNode(hasTestTag(CameraTags.REVIEW))
        // "on" is recorded only once on() returned, i.e. after the overlay's draw pass reported a white frame.
        assertEquals("screen light around the capture", listOf("on", "capture", "off"), dark.screenLight)
        assertEquals("flash asked of the camera", listOf(FlashMode.AUTO), dark.flashes)
        assertEquals("encrypted captures on disk", 1, captureFiles().size)
    }

    @Test
    fun frontFlashAutoInGoodLightTakesThePhotoWithoutTheWhiteScreen() {
        val bright = FakeCameraSession(lowLight = false)
        installFakeCamera(bright)
        frontPhoto()

        compose.awaitNode(hasTestTag(CameraTags.REVIEW))
        assertEquals("screen light", emptyList<String>(), bright.screenLight)
        compose.awaitNoNode(hasTestTag(CameraTags.SCREEN_FLASH))
    }

    /** Opens the camera, flips to the front lens (Flash Auto, the default) and taps the shutter. */
    private fun frontPhoto() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Switch to front camera"))
        compose.onNode(described("Switch to front camera")).performClick()
        compose.awaitNode(described("Switch to rear camera"))
        compose.awaitNode(described("Take photo"))
        compose.onNode(described("Take photo")).performClick()
    }

    private companion object {
        const val RED_MIN = 0.8f
        const val OTHER_MAX = 0.2f
    }
}
