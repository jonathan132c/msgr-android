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
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-31.20-ANDROID AC1 and AC2 over the stateless review screen, the production composables with no slot injected
 * (the screen draws the toggle itself, so the route cannot miss it): with View once on the My story row is inert and
 * reads "Not available for view-once" while a pick made before is kept but not live; My story is MEASURED at 45 %
 * (the avatar tile blended with the sheet behind it), the note, the toggle's 44dp size and place, its white fill with
 * dark ink and its off look are read from rendered pixels and bounds; the toggle is a Switch named "View once on" /
 * "View once off"; and the plan the screen sends carries the flag. The artboard is CameraSend.dc.html L54, L80-L94.
 */
@RunWith(AndroidJUnit4::class)
class CameraViewOnceScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val rows =
        listOf(
            ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 3),
            ConversationRow("union", ConversationKind.Group, title = "Tenants Union", lastMessageAt = 2),
            ConversationRow("dad", peerAci = "aci-dad", title = "Dad", lastMessageAt = 1),
        )
    private val targets = SendSheetRules.targets(rows, emptyList(), "aci-self", groupSizes = mapOf("union" to 5))
    private val state = CameraSendState()
    private val sends = mutableListOf<Pair<CaptureSendPlan, String?>>()
    private var density = Density(1f)
    private var tile = Color.Unspecified

    private fun show(photo: ReviewPhoto = ReviewPhoto.Shown(ImageBitmap(PHOTO_EDGE, PHOTO_EDGE))) {
        compose.setContent {
            density = LocalDensity.current
            MsgrTheme {
                tile = MsgrColors.bannerTileDirect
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

    private fun row(key: String): SemanticsNodeInteraction {
        val tag = hasTestTag(CameraTags.sendRow(key))
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(tag)
        return compose.onNode(tag)
    }

    private fun toggle(): SemanticsNodeInteraction = compose.onNodeWithTag(CameraTags.VIEW_ONCE)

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
    fun myStoryIsNotSelectableAndReadsNotAvailableWhileViewOnceIsOn() {
        show()
        row("story").assertTextContains("Visible for 24 hours")
        row("story").performClick()
        row("chat:mara").performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextContains("Send to 2")

        toggle().performClick()

        row("story").assertIsNotEnabled().assertIsOff().assertTextContains("Not available for view-once")
        compose.onNode(hasText("Visible for 24 hours")).assertDoesNotExist()
        assertTrue("the My story pick is retained: ${state.selection}", "story" in state.selection)
        // The retained pick is not live: Send counts Mara alone.
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextContains("Send to 1")

        row("story").performClick()
        assertTrue("a tap on the inert row changed the pick: ${state.selection}", "story" in state.selection)
        assertEquals("the pick was not toggled off by a tap", listOf("story", "chat:mara"), state.selection.toList())

        toggle().performClick()

        row("story").assertIsOn().assertTextContains("Visible for 24 hours")
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextContains("Send to 2")
    }

    @Test
    fun myStoryOnlyWithViewOnceCannotBeSent() {
        show()
        row("story").performClick()
        toggle().performClick()

        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsNotEnabled().assertTextContains("Choose who to send to")
        assertEquals("sends", 0, sends.size)
    }

    @Test
    fun myStoryRendersAtFortyFivePercentWhileViewOnceIsOn() {
        show()
        val off = storyTileAndBackdrop()
        assertColor("the tile at full opacity", tile.compositeOver(off.second), off.first, tolerance = 2)

        toggle().performClick()
        compose.waitForIdle()

        val on = storyTileAndBackdrop()
        val full = tile.compositeOver(on.second)
        val expected =
            Color(
                red = on.second.red + CameraSendDimens.DISABLED_ALPHA * (full.red - on.second.red),
                green = on.second.green + CameraSendDimens.DISABLED_ALPHA * (full.green - on.second.green),
                blue = on.second.blue + CameraSendDimens.DISABLED_ALPHA * (full.blue - on.second.blue),
            )
        assertColor("the tile at 45 % over the sheet", expected, on.first, tolerance = 3)
        assertTrue("the tile did not change: ${off.first.channels()}", off.first != on.first)
    }

    /** The My story avatar tile's pixel (clear of its initials) and the sheet's pixel beside the row. */
    private fun storyTileAndBackdrop(): Pair<Color, Color> {
        val image = row("story").captureToImage().toPixelMap()
        val centre = image.height / 2
        val tilePixel = image[px(TILE_X_DP), centre - px(TILE_ABOVE_CENTRE_DP)]
        val backdrop = image[px(BACKDROP_X_DP), centre]
        return tilePixel to backdrop
    }

    @Test
    fun theSheetNoteExplainsStoriesAreOffWhileViewOnceIsOnAndReturnsToTheLocationNoteAfter() {
        show()
        val note = compose.onNodeWithTag(CameraTags.SEND_NOTE)
        note.assertTextEquals("Location data is removed")

        toggle().performClick()
        note.assertTextEquals("View once: not available for stories")

        toggle().performClick()
        note.assertTextEquals("Location data is removed")
    }

    @Test
    fun theToggleIs44dpAfterTheCaptionFieldWithEightDpBetweenAndTheSameCentreLine() {
        show()
        val field = compose.onNodeWithTag(CameraTags.MESSAGE_FIELD).getBoundsInRoot()
        val bounds = toggle().assertWidthIsEqualTo(44.dp).assertHeightIsEqualTo(44.dp).getBoundsInRoot()

        assertNear("the gap after the field", 8f, (bounds.left - field.right).value)
        assertNear("the vertical centres", (field.top + field.bottom).value / 2, (bounds.top + bounds.bottom).value / 2)
    }

    @Test
    fun theToggleIsWhiteWithDarkInkWhileOnAndTheCameraChipWithWhiteInkWhileOff() {
        show()
        val backdrop = backdropBesideToggle()
        val offFill = Color.Black.copy(alpha = 0.42f).compositeOver(backdrop)
        val onFill = Color.White.copy(alpha = 0.95f).compositeOver(backdrop)

        val off = toggle().captureToImage().toPixelMap()
        assertColor("the off fill", offFill, off[px(TOGGLE_CENTRE_DP), px(TOGGLE_RIM_DP)], tolerance = 3)
        val glyph = brightest(off).channels()
        assertTrue("the off glyph is not white: $glyph", glyph.all { it >= WHITE_INK })

        toggle().performClick()
        compose.waitForIdle()

        val on = toggle().captureToImage().toPixelMap()
        assertColor("the on fill", onFill, on[px(TOGGLE_CENTRE_DP), px(TOGGLE_RIM_DP)], tolerance = 3)
        assertColor("the on glyph ink", Color(DARK_INK), darkest(on), tolerance = INK_TOLERANCE)
    }

    /** The pixel just outside the toggle's start edge, in the gap the options row leaves: what shows behind it. */
    private fun backdropBesideToggle(): Color {
        val bounds = toggle().getBoundsInRoot()
        val root = compose.onNodeWithTag(CameraTags.REVIEW).captureToImage().toPixelMap()
        val x = px(bounds.left.value - GAP_PROBE_DP)
        return root[x, px((bounds.top.value + bounds.bottom.value) / 2)]
    }

    private fun brightest(image: PixelMap): Color = glyphBox(image).maxBy { it.channels().sum() }

    private fun darkest(image: PixelMap): Color = glyphBox(image).minBy { it.channels().sum() }

    /** The pixels of the central glyph box: where the "1" is drawn, clear of the circle's rim. */
    private fun glyphBox(image: PixelMap): List<Color> {
        val half = px(GLYPH_BOX_DP) / 2
        val cx = image.width / 2
        val cy = image.height / 2
        return (cy - half until cy + half).flatMap { y -> (cx - half until cx + half).map { x -> image[x, y] } }
    }

    @Test
    fun theToggleIsASwitchNamedByItsStateWithNoGlyphTextOfItsOwn() {
        show()
        val switch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

        compose.onNodeWithContentDescription("View once off").assertIsOff().assert(switch).assertHasClickAction()
        val text = toggle().fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
        assertNull("the glyph is read as text", text)
        compose.onNodeWithContentDescription("View once off").performClick()

        compose.onNodeWithContentDescription("View once on").assertIsOn().assert(switch)
        compose.onNodeWithContentDescription("View once off").assertDoesNotExist()
        assertTrue("state.viewOnce", state.viewOnce)
    }

    @Test
    fun aClipHasNoViewOnceToggle() {
        show(ReviewPhoto.Video)

        toggle().assertDoesNotExist()
    }

    @Test
    fun theToggleIsInertWhileASendRuns() {
        show()
        row("chat:dad").performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()
        assertTrue("sending", state.sending)

        toggle().assertIsNotEnabled().performClick()

        assertEquals("view once flipped while sending", false, state.viewOnce)
    }

    @Test
    fun theSendCarriesViewOnceAndNeverMyStory() {
        show()
        row("story").performClick()
        row("chat:mara").performClick()
        toggle().performClick()

        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        val plan = sends.single().first
        assertTrue("the plan's viewOnce: $plan", plan.viewOnce)
        assertEquals("the plan's story", false, plan.story)
        assertEquals("the plan's chats", listOf("mara"), plan.chats.map { it.id })
    }

    private fun assertNear(
        what: String,
        expected: Float,
        actual: Float,
    ) = assertTrue("$what: expected $expected dp, was $actual dp", abs(expected - actual) <= TOLERANCE_DP)

    private companion object {
        const val PHOTO_EDGE = 4
        const val TOLERANCE_DP = 1f

        // Row-local probes (dp): the avatar tile starts at 4dp and is 38dp, the row 52dp, so 19dp in and 16dp above
        // the centre is tile, clear of its initials; 1dp in is the sheet's own background.
        const val TILE_X_DP = 23f
        const val TILE_ABOVE_CENTRE_DP = 16f
        const val BACKDROP_X_DP = 1f

        // Toggle-local probes: top centre, just inside the 44dp circle; the glyph box is 16dp square at its centre.
        const val TOGGLE_CENTRE_DP = 22f
        const val TOGGLE_RIM_DP = 4f
        const val GLYPH_BOX_DP = 16f
        const val GAP_PROBE_DP = 4f
        const val WHITE_INK = 235
        const val INK_TOLERANCE = 24
        const val DARK_INK = 0xFF0F1315
    }
}
