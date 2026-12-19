// Fixture colours and the photo's size are literal test numbers.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.FaceFinder
import app.msgr.android.attachments.LocalFaceFinder
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.NormRect
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * MSGR-11.278-ANDROID nit 4, through the production review route over a flat photo and a fake face finder that answers
 * one centred area, with a text item added over it: (a) a blur area's "Remove blur" action exists ONLY while Blur faces
 * is on and no tool is (the touch gestures' own condition), so TalkBack never offers a removal the touch layer would
 * refuse while Text, Draw or Crop is on; (b) the text item's accessibility node is a LATER sibling than the blur area's
 * under the canvas's semantics node (drawn and hit-tested first), so it wins explore-by-touch where the two overlap.
 * The real TalkBack check stays a pending step in docs/manual-tests.md. Every wait is on a node, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraBlurTextAccessTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    @After
    fun clean() {
        captureDir().deleteRecursively()
    }

    private val centred = NormRect(0.3f, 0.3f, 0.7f, 0.7f)

    private fun openWithBlurredAreaAndText() {
        val id = seedPhotoCapture(jpeg = darkJpeg())
        compose.setContent {
            MsgrTheme {
                CompositionLocalProvider(LocalFaceFinder provides FaceFinder { listOf(centred) }) {
                    CameraReviewRoute(id, onRetake = {}, onDiscarded = {}, onSent = {})
                }
            }
        }
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        compose.onNode(described("Blur faces") and hasTestTag(CameraTags.EDIT_BLUR)).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_BLUR_AREA))
        compose.onNode(described("Add text")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performTextInput("Hi")
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performImeAction()
        compose.awaitNoNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_ITEM))
    }

    private fun areaOffersRemove(): Boolean {
        val config = compose.onNodeWithTag(CameraTags.EDIT_BLUR_AREA).fetchSemanticsNode().config
        return SemanticsActions.OnClick in config
    }

    private fun darkJpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.rgb(32, 32, 32))
        return ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }.toByteArray()
    }

    /** This node's subtree in drawing order (parents before their children, earlier siblings before later ones). */
    private fun SemanticsNode.inOrder(): List<SemanticsNode> = listOf(this) + children.flatMap { it.inOrder() }

    @Test
    fun noRemoveBlurActionWhileTextIsOn() {
        openWithBlurredAreaAndText()

        assertFalse("'Remove blur' is offered while the Text tool is on", areaOffersRemove())
    }

    @Test
    fun noRemoveBlurActionWhileDrawOrCropIsOn() {
        openWithBlurredAreaAndText()

        compose.onNode(described("Draw")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CANVAS))
        assertFalse("'Remove blur' is offered while Draw is on", areaOffersRemove())

        compose.onNode(described("Crop and rotate")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CROP_FRAME))
        assertFalse("'Remove blur' is offered while Crop is on", areaOffersRemove())
    }

    @Test
    fun theRemoveBlurActionIsBackWithEveryToolOff() {
        openWithBlurredAreaAndText()

        compose.onNode(described("Add text")).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { areaOffersRemove() }

        assertTrue("'Remove blur' is back once no tool is on", areaOffersRemove())
    }

    @Test
    fun theTextItemSitsAboveTheOverlappingBlurAreaAndKeepsItsOwnClick() {
        openWithBlurredAreaAndText()

        val area = compose.onNodeWithTag(CameraTags.EDIT_BLUR_AREA).fetchSemanticsNode()
        val item = compose.onNodeWithTag(CameraTags.EDIT_TEXT_ITEM).fetchSemanticsNode()
        val centre = item.boundsInRoot.center
        val message = "the text item's centre $centre lies inside the blur area ${area.boundsInRoot}"
        assertTrue(message, area.boundsInRoot.contains(centre))

        val canvas = compose.onNodeWithTag(CameraTags.EDIT_CANVAS, useUnmergedTree = true).fetchSemanticsNode()
        val order = canvas.inOrder().map { it.id }
        assertTrue(
            "the text item (${order.indexOf(item.id)}) is a later sibling than the blur area (${order.indexOf(area.id)})",
            order.indexOf(area.id) in 0 until order.indexOf(item.id),
        )
        assertTrue("the text item keeps its own click", SemanticsActions.OnClick in item.config)
    }
}
