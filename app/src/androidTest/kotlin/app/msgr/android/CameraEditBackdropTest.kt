// The fixture's size and colour are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.CameraSendDimens
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.22-ANDROID (review round 2): while a tool is on, the strip the panels reserve at the capture area's bottom
 * is the opaque camera backdrop, never the unedited original drawn under the overlay. The fake photo is a tall solid green,
 * so ContentScale.Fit reaches the capture area's bottom down its middle; the sampled pixel sits in Draw's 8dp gap
 * between the two panel rows, below the edit canvas and clear of every chip and swatch.
 */
@RunWith(AndroidJUnit4::class)
class CameraEditBackdropTest {
    private val camera = FakeCameraRule(FakeCameraSession(photo = fixtureJpeg(PHOTO, width = 60, height = 400)))
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(camera)
            .around(compose)

    @Test
    fun theStripUnderTheDrawPanelsIsTheBackdropNotTheOriginalPhoto() {
        compose.reviewPhoto()
        compose.onNode(described("Draw")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CANVAS))

        val capture = compose.onNodeWithTag(CameraTags.REVIEW_CAPTURE).captureToImage().asAndroidBitmap()
        // The gap between Draw's two rows: above the bottom row (editPanelBottom + one row), half the row gap up.
        val up =
            with(compose.density) {
                (CameraSendDimens.editPanelBottom + CameraSendDimens.editPanelSize + 4.dp).toPx()
            }
        val pixel = capture.getPixel(capture.width / 2, (capture.height - up).toInt())

        assertFarFromColour("the strip under the panels", PHOTO, pixel, QUADRANT_TOLERANCE)
        assertNearColour("the strip under the panels", CameraDimens.background.toArgb(), pixel, QUADRANT_TOLERANCE)
    }

    private companion object {
        val PHOTO = Color.rgb(30, 200, 60)
    }
}
