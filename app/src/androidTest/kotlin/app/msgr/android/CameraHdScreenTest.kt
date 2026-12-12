package app.msgr.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraReviewScreen
import app.msgr.android.ui.camera.CameraSendState
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.ReviewPhoto
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-31.7-ANDROID AC4 over the stateless review screen, the production composables with no slot injected (the
 * screen draws the HD toggle itself, so the route cannot miss it): "High quality on" / "High quality off" as a Switch,
 * the white fill with dark ink while on and the dark chip with white ink while off read from rendered pixels, and the
 * artboard's geometry (CameraSend.dc.html L52-L56, L82, L91-L92) read from measured bounds: 44dp tall, at least 44dp
 * wide, 8dp after View once (after the field on a clip), on the field's centre line and 12dp from the screen edge.
 */
@RunWith(AndroidJUnit4::class)
class CameraHdScreenTest {
    private val compose = createComposeRule()
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(scale).around(compose)

    private val rows = listOf(ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 3))
    private val targets = SendSheetRules.targets(rows, emptyList(), "aci-self")
    private val state = CameraSendState()
    private val sends = mutableListOf<Pair<CaptureSendPlan, String?>>()
    private var density = Density(1f)

    private fun show(photo: ReviewPhoto = ReviewPhoto.Shown(ImageBitmap(PHOTO_EDGE, PHOTO_EDGE))) {
        compose.setContent {
            density = LocalDensity.current
            MsgrTheme {
                CameraReviewScreen(
                    photo = photo,
                    targets = targets,
                    state = state,
                    onRetake = {},
                    onSend = { plan, caption -> sends += plan to caption },
                )
            }
        }
    }

    private fun hd(): SemanticsNodeInteraction = compose.onNodeWithTag(CameraTags.HD)

    private fun px(value: Float): Int = (value * density.density).toInt()

    private fun Color.channels(): List<Int> {
        val argb = toArgb()
        return listOf((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
    }

    private fun assertColor(
        what: String,
        expected: Color,
        actual: Color,
        tolerance: Int,
    ) {
        val gaps = expected.channels().zip(actual.channels()) { e, a -> abs(e - a) }
        val message = "$what: expected ${expected.channels()} (+/-$tolerance), was ${actual.channels()}"
        assertTrue(message, gaps.all { it <= tolerance })
    }

    @Test
    fun theToggleIsASwitchNamedHighQualityOffThenOnWithNoGlyphTextOfItsOwn() {
        show()
        val switch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

        compose.onNodeWithContentDescription("High quality off").assertIsOff().assert(switch).assertHasClickAction()
        assertNull("the HD glyph is read as text", hd().fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text))
        compose.onNodeWithContentDescription("High quality off").performClick()

        compose.onNodeWithContentDescription("High quality on").assertIsOn().assert(switch)
        compose.onNodeWithContentDescription("High quality off").assertDoesNotExist()
        assertTrue("state.hd after the tap", state.hd)
    }

    @Test
    fun aDefaultOfOnStartsTheToggleOn() {
        val on = CameraSendState(hdDefault = true)
        compose.setContent {
            MsgrTheme { CameraReviewScreen(ReviewPhoto.Video, targets, on, onRetake = {}, onSend = { _, _ -> }) }
        }

        compose.onNodeWithContentDescription("High quality on").assertIsOn()
    }

    @Test
    fun theToggleIsWhiteWithDarkInkWhileOnAndTheCameraChipWithWhiteInkWhileOff() {
        show()
        val backdrop = backdropBesideToggle()

        val off = hd().captureToImage().toPixelMap()
        assertColor("the off fill", Color.Black.copy(alpha = 0.42f).compositeOver(backdrop), rim(off), tolerance = 3)
        val glyph = brightest(off).channels()
        assertTrue("the off glyph is not white: $glyph", glyph.all { it >= WHITE_INK })

        hd().performClick()
        compose.waitForIdle()

        val on = hd().captureToImage().toPixelMap()
        assertColor("the on fill", Color.White.copy(alpha = 0.95f).compositeOver(backdrop), rim(on), tolerance = 3)
        assertColor("the on glyph ink", Color(DARK_INK), darkest(on), tolerance = INK_TOLERANCE)
    }

    @Test
    fun theToggleIs44dpTallAtLeast44WideEightDpAfterViewOnceOnTheFieldsCentreLineAnd12dpFromTheEdge() {
        show()
        val screen = compose.onNodeWithTag(CameraTags.REVIEW).getBoundsInRoot()
        val field = compose.onNodeWithTag(CameraTags.MESSAGE_FIELD).getBoundsInRoot()
        val once = compose.onNodeWithTag(CameraTags.VIEW_ONCE).getBoundsInRoot()
        val bounds = hd().assertHeightIsEqualTo(44.dp).getBoundsInRoot()

        val width = (bounds.right - bounds.left).value
        assertTrue("width $width dp is under the 44dp touch target", width >= 44f - TOLERANCE_DP)
        assertNear("the gap after View once", 8f, (bounds.left - once.right).value)
        assertNear("the vertical centres", (field.top + field.bottom).value / 2, (bounds.top + bounds.bottom).value / 2)
        assertNear("the gap to the screen edge", 12f, (screen.right - bounds.right).value)
    }

    @Test
    fun onAClipTheToggleIsShownAfterTheFieldAndViewOnceIsAbsent() {
        show(ReviewPhoto.Video)
        val field = compose.onNodeWithTag(CameraTags.MESSAGE_FIELD).getBoundsInRoot()

        compose.onNodeWithTag(CameraTags.VIEW_ONCE).assertDoesNotExist()
        val bounds = hd().getBoundsInRoot()
        assertNear("the gap after the field", 8f, (bounds.left - field.right).value)
    }

    @Test
    fun noToggleIsOfferedWhileNothingIsShown() {
        show(ReviewPhoto.Loading)

        hd().assertDoesNotExist()
    }

    @Test
    fun theToggleIsDrawnButInertWhileASendRuns() {
        show()
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(hasTestTag(CameraTags.sendRow("chat:mara")))
        compose.onNodeWithTag(CameraTags.sendRow("chat:mara")).performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()
        assertTrue("sending", state.sending)

        hd().assertIsNotEnabled().performClick()

        assertEquals("hd flipped while sending", false, state.hd)
    }

    @Test
    fun theSendCarriesHdAndItWorksWithViewOnce() {
        show()
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(hasTestTag(CameraTags.sendRow("chat:mara")))
        compose.onNodeWithTag(CameraTags.sendRow("chat:mara")).performClick()
        compose.onNodeWithTag(CameraTags.VIEW_ONCE).performClick()
        hd().performClick()

        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        val plan = sends.single().first
        assertEquals("the plan's hd and viewOnce", true to true, plan.hd to plan.viewOnce)
    }

    @Test
    fun withAnimationsOffTheFillIsStillExactAndATapStillToggles() {
        scale.set("0")
        show()
        val backdrop = backdropBesideToggle()

        val offFill = Color.Black.copy(alpha = 0.42f).compositeOver(backdrop)
        assertColor("the flat off fill", offFill, rim(hd().captureToImage().toPixelMap()), tolerance = 3)
        hd().performClick()
        compose.waitForIdle()

        assertTrue("state.hd with animations off", state.hd)
        val onFill = Color.White.copy(alpha = 0.95f).compositeOver(backdrop)
        assertColor("the flat on fill", onFill, rim(hd().captureToImage().toPixelMap()), tolerance = 3)
    }

    /** What shows behind the toggle: the pixel just outside its start edge, in the 8dp gap before it. */
    private fun backdropBesideToggle(): Color {
        val bounds = hd().getBoundsInRoot()
        val root = compose.onNodeWithTag(CameraTags.REVIEW).captureToImage().toPixelMap()
        return root[px(bounds.left.value - GAP_PROBE_DP), px((bounds.top.value + bounds.bottom.value) / 2)]
    }

    private fun rim(image: PixelMap): Color = image[image.width / 2, px(RIM_DP)]

    private fun brightest(image: PixelMap): Color = glyphBox(image).maxBy { it.channels().sum() }

    private fun darkest(image: PixelMap): Color = glyphBox(image).minBy { it.channels().sum() }

    /** The pixels of the central box where "HD" is drawn, clear of the pill's rim. */
    private fun glyphBox(image: PixelMap): List<Color> {
        val halfW = px(GLYPH_BOX_W_DP) / 2
        val halfH = px(GLYPH_BOX_H_DP) / 2
        val cx = image.width / 2
        val cy = image.height / 2
        return (cy - halfH until cy + halfH).flatMap { y -> (cx - halfW until cx + halfW).map { x -> image[x, y] } }
    }

    private fun assertNear(
        what: String,
        expected: Float,
        actual: Float,
    ) = assertTrue("$what: expected $expected dp, was $actual dp", abs(expected - actual) <= TOLERANCE_DP)

    private companion object {
        const val PHOTO_EDGE = 4
        const val TOLERANCE_DP = 1f
        const val RIM_DP = 4f
        const val GLYPH_BOX_W_DP = 22f
        const val GLYPH_BOX_H_DP = 12f
        const val GAP_PROBE_DP = 4f
        const val WHITE_INK = 235
        const val INK_TOLERANCE = 24
        const val DARK_INK = 0xFF0F1315
    }
}
