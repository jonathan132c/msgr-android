package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.floor

/**
 * MSGR-27.2-ANDROID AC1 + AC2, in both themes on a paused test clock. AC1: holding the shared PrimaryButton draws its
 * accent fill grown by exactly 1dp on every side with its 18dp corner +1dp (the probe's drawn shape, and a scene pixel
 * just outside the button's edge turning from background to fill — red before the change: still background), while
 * its own bounds and its neighbours' are unchanged; the spring overshoots, then settles at exactly +1dp; release and
 * cancel both restore the rest shape. AC2: a held no-fill icon button shows exactly the raised colour (red before the
 * change: the background), grown 1dp in its circle; with the animator duration scale at 0 every frame after the press
 * is already settled, while at 1 the frames pass through intermediate progress.
 */
@RunWith(AndroidJUnit4::class)
class PressIndicationTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val animatorScale = AnimatorScaleRule()

    private val recorder = PressRecorder()
    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false

    /** One setContent per test (the rule allows no second); later scenes swap the state it reads. */
    private fun show(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        recorder.clear()
        compose.runOnIdle {
            sceneDark = dark
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                CompositionLocalProvider(LocalPressProbe provides recorder) {
                    MsgrTheme(dark = sceneDark) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(paletteFor(sceneDark).background)
                                .padding(SCENE_INSET.dp)
                                .testTag(SCENE),
                        ) { scene() }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
    }

    private fun density(): Float = compose.density.density

    @Composable
    private fun PrimaryScene() {
        Column(Modifier.padding(horizontal = SCENE_INSET.dp), verticalArrangement = Arrangement.spacedBy(GAP.dp)) {
            Text("Above", modifier = Modifier.testTag(ABOVE))
            PrimaryButton("Turn on backups", enabled = true, onClick = {}, tag = PRIMARY)
            PrimaryButton("Below", enabled = true, onClick = {}, tag = BELOW)
        }
    }

    /** The scene pixel 1px outside the button's left edge, mid-height: inside the 2.625px grown band. */
    private fun outsidePixel(): Int {
        val button = compose.onNodeWithTag(PRIMARY).boundsPx()
        val sceneBounds = compose.onNodeWithTag(SCENE).boundsPx()
        val image = compose.onNodeWithTag(SCENE).captureToImage().asAndroidBitmap()
        val x = floor(button.left - sceneBounds.left).toInt() - 1
        val y = (button.center.y - sceneBounds.top).toInt()
        return image.getPixel(x, y)
    }

    @Test
    fun holdingThePrimaryButtonGrowsItsFillOneDpWhileNeighboursStayPut() {
        listOf(true, false).forEach { dark ->
            val theme = if (dark) "dark" else "light"
            val background = paletteFor(dark).background.toArgb()
            show(dark) { PrimaryScene() }
            val button = compose.onNodeWithTag(PRIMARY)
            val restBounds = button.boundsPx()
            val above = compose.onNodeWithTag(ABOVE).boundsPx()
            val below = compose.onNodeWithTag(BELOW).boundsPx()
            val rest = recorder.last(restBounds, raised = false)
            assertEquals("$theme rest progress", 0f, rest.progress)
            assertGrownBy("$theme rest shape is the button's own box", ownBox(restBounds), rest.drawn, 0f)
            val restCorner = MsgrDimens.primaryButtonCorner.value * density()
            assertEquals("$theme rest corner", restCorner, rest.corner, PRESS_EPS)
            val restOutside = outsidePixel()
            assertTrue("$theme outside pixel at rest ${hex(restOutside)}", nearColor(restOutside, background))

            recorder.clear()
            button.pressAndHold()
            compose.stepPressFrames(FRAMES)
            val held = recorder.last(restBounds, raised = false)
            val px = PressGrowth.GROWTH_DP * density()
            assertEquals("$theme held progress", 1f, held.progress)
            assertGrownBy("$theme held fill", rest.drawn, held.drawn, px)
            assertEquals("$theme held corner", restCorner + px, held.corner, PRESS_EPS)
            val peak = recorder.inside(restBounds, raised = false).maxOf { it.progress }
            assertTrue("$theme spring peak progress $peak: no overshoot", peak > 1f)
            assertEquals("$theme button bounds while held", restBounds, button.boundsPx())
            assertEquals("$theme neighbour above while held", above, compose.onNodeWithTag(ABOVE).boundsPx())
            assertEquals("$theme neighbour below while held", below, compose.onNodeWithTag(BELOW).boundsPx())
            val outside = outsidePixel()
            assertFalse("$theme outside pixel while held ${hex(outside)} is still background", nearColor(outside, background))

            button.releasePress()
            compose.settlePress()
            val released = recorder.last(restBounds, raised = false)
            assertEquals("$theme released progress", 0f, released.progress)
            assertGrownBy("$theme released shape", rest.drawn, released.drawn, 0f)
            val after = outsidePixel()
            assertTrue("$theme outside pixel after release ${hex(after)}", nearColor(after, background))

            button.pressAndHold()
            compose.settlePress()
            button.cancelPress()
            compose.settlePress()
            assertEquals("$theme cancelled progress", 0f, recorder.last(restBounds, raised = false).progress)
        }
    }

    @Composable
    private fun IconScene() {
        Box(Modifier.padding(SCENE_INSET.dp).size(ICON_DP.dp).clickable {}.testTag(ICON))
    }

    private fun centrePixel(tag: String): Int {
        val image = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        return image.getPixel(image.width / 2, image.height / 2)
    }

    @Test
    fun aHeldNoFillIconButtonShowsTheRaisedFillGrownOneDp() {
        listOf(true, false).forEach { dark ->
            val theme = if (dark) "dark" else "light"
            val palette = paletteFor(dark)
            show(dark) { IconScene() }
            val icon = compose.onNodeWithTag(ICON)
            val bounds = icon.boundsPx()
            val rest = centrePixel(ICON)
            assertTrue("$theme rest centre ${hex(rest)} is not the background", sameColor(rest, palette.background.toArgb()))
            assertTrue("$theme a raised fill drawn at rest", recorder.inside(bounds, raised = true).isEmpty())

            icon.pressAndHold()
            compose.settlePress()
            val pressed = centrePixel(ICON)
            assertTrue(
                "$theme held centre ${hex(pressed)} is not raised ${hex(palette.raised.toArgb())}",
                sameColor(pressed, palette.raised.toArgb()),
            )
            val held = recorder.last(bounds, raised = true)
            val px = PressGrowth.GROWTH_DP * density()
            assertEquals("$theme held progress", 1f, held.progress)
            assertGrownBy("$theme raised shape", ownBox(bounds), held.drawn, px)
            // A square no-fill control presses as a circle: radius half its side, +1dp.
            assertEquals("$theme raised corner", bounds.width / 2 + px, held.corner, PRESS_EPS)
            assertEquals("$theme bounds while held", bounds, icon.boundsPx())

            icon.releasePress()
            compose.settlePress()
            val after = centrePixel(ICON)
            assertTrue("$theme centre after release ${hex(after)}", sameColor(after, palette.background.toArgb()))
        }
    }

    /** Progress the icon's raised fill drew in the frames after a press, stepping the paused clock frame by frame. */
    private fun progressAfterPress(): List<Float> {
        show(dark = true) { IconScene() }
        val icon = compose.onNodeWithTag(ICON)
        val bounds = icon.boundsPx()
        icon.pressAndHold()
        compose.stepPressFrames(FRAMES)
        val drawn = recorder.inside(bounds, raised = true).map { it.progress }
        icon.releasePress()
        compose.settlePress()
        return drawn
    }

    @Test
    fun withAnimationsOffThePressAppearsWithoutAnimation() {
        animatorScale.set("0")
        val off = progressAfterPress()
        assertTrue("scale 0 drew nothing after the press", off.isNotEmpty())
        assertEquals("scale 0: every frame after the press is settled, got $off", listOf(1f), off.distinct())
    }

    @Test
    fun withAnimationsOnThePressSpringsThroughIntermediateFrames() {
        animatorScale.set("1")
        val on = progressAfterPress()
        assertTrue("scale 1 drew no intermediate frame: $on", on.any { it > 0f && it < 1f })
        assertEquals("scale 1 settles at 1, got $on", 1f, on.last())
    }

    private companion object {
        const val SCENE = "press.scene"
        const val ABOVE = "press.above"
        const val PRIMARY = "press.primary"
        const val BELOW = "press.below"
        const val ICON = "press.icon"
        const val SCENE_INSET = 24
        const val GAP = 16
        const val ICON_DP = 44
        const val FRAMES = 25
    }
}
