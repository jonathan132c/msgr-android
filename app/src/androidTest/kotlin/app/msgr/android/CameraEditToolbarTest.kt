package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.CaptureSender
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.PhotoEdits
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * MSGR-31.9-ANDROID AC4 (the complete four-tool toolbar, CameraSend.dc.html L83/L88): a photo shows "Crop and rotate",
 * "Draw", "Add text" and "Blur faces" as four Off switches, each MEASURED at least 44dp, in that order 6dp apart at the
 * top right; Blur faces is its own switch (Crop and Draw leave it on, as the artboard's `blur` apart from `tool`); the
 * active chip is white and the idle one dark, read from captured pixels; a clip offers no Blur faces.
 *
 * MSGR-31.22-ANDROID AC4, through MainActivity over the fake camera: a photo's toolbar offers "Crop and rotate" and
 * "Draw" as switches that start Off, exclude each other and are each MEASURED at least 44dp; Draw offers "Undo stroke",
 * disabled before a stroke and enabled after one; a clip shows neither tool and its toolbar slot is empty. Choosing
 * Square changes the crop frame's measured bounds to a square, unlike the whole-photo frame before it. The route case
 * proves the production wiring: after a Square crop, Send hands the sender an edit list holding that crop (red against a
 * route that sends PhotoEdits.None). Every wait is on the effect's own node, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraEditToolbarTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val probe = EditProbeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(probe)
            .around(compose)

    @After
    fun clean() {
        captureDir().deleteRecursively()
    }

    private val crop get() = compose.onNode(described("Crop and rotate") and hasTestTag(CameraTags.EDIT_CROP))
    private val draw get() = compose.onNode(described("Draw") and hasTestTag(CameraTags.EDIT_DRAW))

    private val text get() = compose.onNode(described("Add text") and hasTestTag(CameraTags.EDIT_TEXT))
    private val blur get() = compose.onNode(described("Blur faces") and hasTestTag(CameraTags.EDIT_BLUR))

    @Test
    fun aPhotoShowsFourToolsAsOffSwitchesOfAtLeast44dp() {
        compose.reviewPhotoViaRoute()

        listOf(crop, draw, text, blur).forEach { it.assertIsOff().assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp) }
        compose.onNodeWithTag(CameraTags.EDIT_TOOLBAR).onChildren().assertCountEquals(4)
    }

    @Test
    fun theFourToolsSitInOrderSixDpApartOnTheDarkChipAtTheTopRight() {
        compose.reviewPhotoViaRoute()

        val lefts = listOf(crop, draw, text, blur).map { it.getBoundsInRoot().left.value }
        lefts.zipWithNext().forEach { (a, b) ->
            assertTrue("each tool sits 44dp + 6dp after the one before it: $lefts", abs((b - a) - 50f) <= 1f)
        }
        val toolbar = compose.onNodeWithTag(CameraTags.EDIT_TOOLBAR).getBoundsInRoot()
        val root = compose.onRoot().getBoundsInRoot()
        assertTrue("the toolbar's right edge is 12dp from the screen's right: $toolbar in $root", abs((root.right - toolbar.right).value - 12f) <= 1f)
        val retake = compose.onNode(described("Retake")).getBoundsInRoot()
        assertTrue("the toolbar sits on Retake's top row: ${toolbar.top} vs ${retake.top}", abs((toolbar.top - retake.top).value) <= 1f)
    }

    @Test
    fun blurFacesIsItsOwnSwitchBesideTheExclusiveTools() {
        compose.reviewPhotoViaRoute()

        blur.performClick()
        blur.assertIsOn()
        crop.performClick()
        crop.assertIsOn()
        blur.assertIsOn()
        draw.performClick()
        draw.assertIsOn()
        crop.assertIsOff()
        blur.assertIsOn()
        blur.performClick()
        blur.assertIsOff()
        draw.assertIsOn()
    }

    @Test
    fun theActiveBlurChipIsWhiteWithDarkInkAndTheIdleOneIsDark() {
        compose.reviewPhotoViaRoute()
        val idle = edgeLuma(blur.captureToImage().asAndroidBitmap())

        blur.performClick()
        blur.assertIsOn()
        val active = edgeLuma(blur.captureToImage().asAndroidBitmap())

        assertTrue("the idle chip is the camera's dark chip: luma $idle", idle < 120)
        assertTrue("the active chip is white .95: luma $active", active > 200)
    }

    private fun edgeLuma(chip: android.graphics.Bitmap): Int {
        val pixel = chip.getPixel(chip.width / 8, chip.height / 2)
        return (android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) + android.graphics.Color.blue(pixel)) / 3
    }

    @Test
    fun theToolsExcludeEachOtherAndATapOnTheOneThatIsOnTurnsItOff() {
        compose.reviewPhotoViaRoute()

        crop.performClick()
        crop.assertIsOn()
        draw.assertIsOff()
        draw.performClick()
        draw.assertIsOn()
        crop.assertIsOff()
        draw.performClick()
        draw.assertIsOff()
        crop.assertIsOff()
    }

    @Test
    fun undoStrokeIsDisabledBeforeAStrokeEnabledAfterOneAndTakesItBack() {
        compose.reviewPhotoViaRoute()
        draw.performClick()
        val undo = compose.onNode(described("Undo stroke") and hasTestTag(CameraTags.EDIT_UNDO))

        undo.assertIsNotEnabled().assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
        compose.dragAStroke()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.size == 1 }
        undo.assertIsEnabled()
        undo.performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.isEmpty() }
        undo.assertIsNotEnabled()
    }

    @Test
    fun aClipShowsOnlyAddText() {
        // MSGR-31.23-ANDROID: this case was "a clip shows neither tool and its toolbar slot is empty"; text is the one
        // edit a clip takes (burned into its frames), so the slot now holds exactly the Add text chip.
        reviewVideoViaRoute()

        compose.onAllNodesWithContentDescription("Crop and rotate").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Draw").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Add text").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Blur faces").assertCountEquals(0)
        compose.onNodeWithTag(CameraTags.EDIT_TOOLBAR).onChildren().assertCountEquals(1)
    }

    @Test
    fun squareMakesTheCropFrameASquareUnlikeTheWholePhotoFrameBefore() {
        compose.reviewPhotoViaRoute()
        crop.performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CROP_FRAME))
        val whole = compose.onNodeWithTag(CameraTags.EDIT_CROP_FRAME).getBoundsInRoot()
        assertTrue("the whole 4:3 photo's frame is not square: ${whole.width} x ${whole.height}", abs((whole.width - whole.height).value) > 2f)

        compose.onNode(described("Square") and hasTestTag(CameraTags.cropRatio(CropRatio.Square.name))).performClick()

        val square = compose.onNodeWithTag(CameraTags.EDIT_CROP_FRAME).getBoundsInRoot()
        assertTrue("the Square frame is square within 1px: ${square.width} x ${square.height}", abs((square.width - square.height).value) <= 1f)
        assertNotEquals("the frame changed with the ratio", whole.width, square.width)
    }

    @Test
    fun aSquareCropReachesTheSenderOnSend() {
        val seen = CopyOnWriteArrayList<PhotoEdits>()
        val sender = CaptureSender { _, _, _, edits, _ -> seen += edits }
        val chat = ConversationFixture.conversation()
        val id = seedPhotoCapture(chat)
        compose.setContent { MsgrTheme { CameraReviewRoute(id, onRetake = {}, onDiscarded = {}, onSent = {}, sender = sender) } }

        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        crop.performClick()
        compose.onNode(described("Square")).performClick()
        val row = hasTestTag(CameraTags.sendRow("chat:${chat.id}"))
        compose.awaitNode(row)
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(row)
        compose.onNode(row).performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { seen.isNotEmpty() }
        assertEquals("one send", 1, seen.size)
        assertEquals("the crop the sender was handed", CropRatio.Square, seen.single().crop?.ratio)
    }

    private fun reviewVideoViaRoute() {
        val store = CaptureStore(targetContext())
        val id = store.newId()
        CaptureStore.prepareVideoTemp(targetContext())
        store.videoTemp(id).writeBytes(fakeVideoClip)
        store.sealVideo(id, store.videoTemp(id))
        compose.setContent { MsgrTheme { CameraReviewRoute(id, onRetake = {}, onDiscarded = {}, onSent = {}) } }
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_VIDEO))
    }
}
