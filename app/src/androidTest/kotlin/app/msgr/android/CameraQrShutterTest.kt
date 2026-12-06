package app.msgr.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.13-ANDROID AC5: with a QR chip showing, the shutter still takes the photo and opens its review — QR analysis
 * is a third use case beside the preview and the capture, never a separate mode, and never gates the shutter. The chip
 * is asserted present at the tap, and "a photo was taken" (one encrypted capture, nothing in MediaStore) and "review
 * opened" are separate assertions.
 */
@RunWith(AndroidJUnit4::class)
class CameraQrShutterTest {
    private val camera = FakeCameraRule()
    private val lookups = CameraQrLookupsRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(camera)
            .around(lookups)
            .around(compose)

    @Test
    fun theShutterTakesAPhotoAndOpensReviewWhileTheChipShows() {
        val mediaBefore = mediaStoreImageCount()
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))
        camera.session.showQr(QrFixtures.desktopLink())
        compose.awaitNode(qrChip("Link this desktop"))

        compose.onNode(qrChip("Link this desktop")).assertExists()
        compose.onNode(described("Take photo")).assertIsEnabled().performClick()

        compose.awaitNode(hasTestTag(CameraTags.REVIEW))
        assertEquals("encrypted captures after the tap", 1, captureFiles().size)
        assertEquals("MediaStore images", mediaBefore, mediaStoreImageCount())
        assertEquals("the chip's tap actions run by the shutter", emptyList<String>(), lookups.calls.toList())
    }
}
