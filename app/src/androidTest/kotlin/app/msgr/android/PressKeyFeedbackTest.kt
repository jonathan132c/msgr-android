package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressFrame
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import app.msgr.android.ui.theme.pressRaised
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-11.214-ANDROID (MSGR-27.2 review nit 2): a focused pressFill / pressRaised button pressed with Enter, D-pad
 * centre or Space shows the same 1dp press as a finger. The ripple is off (LocalRippleConfiguration = null) and these
 * surfaces watched pointers only, so a key press drew nothing. Read from the press probe's drawn geometry (the growth
 * lies outside the node's captureToImage) and, for the unfilled button, a rendered pixel inside its pill: key down →
 * a settled frame grown 1dp per side; key up → back at rest; one click per press, the press node never consuming the
 * key; focus moving away while a key is held releases the press. Red before the fix: no press frame was ever reported
 * for a key press.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class PressKeyFeedbackTest {
    @get:Rule
    val compose = createComposeRule()

    private val recorder = PressRecorder()
    private var textClicks = 0
    private var primaryClicks = 0

    private var inputModes: InputModeManager? = null

    @Before
    fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            inputModes = LocalInputModeManager.current
            CompositionLocalProvider(LocalPressProbe provides recorder) {
                MsgrTheme(dark = true) {
                    Column(
                        Modifier.fillMaxSize().background(paletteFor(true).background).padding(INSET.dp),
                        verticalArrangement = Arrangement.spacedBy(INSET.dp),
                    ) {
                        TextButton(onClick = { textClicks++ }, modifier = Modifier.pressRaised().testTag(TEXT)) {
                            Text("Cancel")
                        }
                        PrimaryButton(label = "Continue", enabled = true, onClick = { primaryClicks++ }, tag = PRIMARY)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        // A keyboard user's input mode: a clickable takes focus only outside touch mode, as after a hardware key.
        compose.runOnIdle {
            assertTrue("keyboard input mode", checkNotNull(inputModes).requestInputMode(InputMode.Keyboard))
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
    }

    /** Touch mode is device-wide: back into it, so the next suite's controls do not start out focused. */
    @After
    fun restoreTouchMode() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun focus(tag: String) {
        node(tag).requestFocus()
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        node(tag).assertIsFocused()
    }

    @Test
    fun enterDpadCentreAndSpaceGrowAFocusedPressRaisedButton() {
        focus(TEXT)
        val bounds = node(TEXT).boundsPx()
        val background = paletteFor(true).background.toArgb()
        val raised = paletteFor(true).raised.toArgb()
        PRESS_KEYS.forEachIndexed { index, key ->
            recorder.clear()
            assertInterior("$key at rest", background)
            node(TEXT).performKeyInput { keyDown(key) }
            compose.settlePress()
            assertGrown("$key TextButton", recorder.last(bounds, raised = true))
            assertInterior("$key held", raised)
            node(TEXT).performKeyInput { keyUp(key) }
            compose.settlePress()
            assertInterior("$key released", background)
            assertEquals("$key: clicks after ${index + 1} presses", index + 1, textClicks)
        }
    }

    @Test
    fun enterDpadCentreAndSpaceGrowAFocusedPressFillButton() {
        focus(PRIMARY)
        val bounds = node(PRIMARY).boundsPx()
        PRESS_KEYS.forEachIndexed { index, key ->
            recorder.clear()
            node(PRIMARY).performKeyInput { keyDown(key) }
            compose.settlePress()
            assertGrown("$key PrimaryButton", recorder.last(bounds, raised = false))
            node(PRIMARY).performKeyInput { keyUp(key) }
            compose.settlePress()
            assertEquals("$key: released progress", 0f, recorder.last(bounds, raised = false).progress)
            assertEquals("$key: clicks after ${index + 1} presses", index + 1, primaryClicks)
        }
    }

    @Test
    fun focusLeavingWhileAKeyIsHeldReleasesThePress() {
        focus(PRIMARY)
        val bounds = node(PRIMARY).boundsPx()
        node(PRIMARY).performKeyInput { keyDown(Key.Enter) }
        compose.settlePress()
        assertGrown("held PrimaryButton", recorder.last(bounds, raised = false))
        focus(TEXT)
        compose.settlePress()
        assertEquals("progress once focus left", 0f, recorder.last(bounds, raised = false).progress)
        node(TEXT).performKeyInput { keyUp(Key.Enter) }
        compose.settlePress()
        assertEquals("no click from a key released elsewhere", 0, primaryClicks)
    }

    private fun assertInterior(
        what: String,
        expected: Int,
    ) {
        val pixel = interiorPixel(TEXT)
        assertTrue("$what: TextButton interior pixel ${hex(pixel)}, expected ${hex(expected)}", sameColor(pixel, expected))
    }

    /** A settled press, drawn as the press node's own box (a Material button's is its touch-target box) grown 1dp. */
    private fun assertGrown(
        what: String,
        frame: PressFrame,
    ) {
        assertEquals("$what settled progress", 1f, frame.progress)
        val px = PressGrowth.GROWTH_DP * compose.density.density
        assertGrownBy("$what drawn shape", ownBox(frame.boundsInRoot), frame.drawn, px)
    }

    /**
     * The rendered pixel 4dp inside [tag]'s left edge, mid-height: inside the button's pill and clear of its label,
     * so the raised fill covers it while pressed and the focus ring (drawn outside the edge) never does.
     */
    private fun interiorPixel(tag: String): Int {
        val bounds = node(tag).boundsPx()
        val bitmap = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        val x = (bounds.left + INTERIOR_DP * compose.density.density).toInt()
        return bitmap.getPixel(x, bounds.center.y.toInt())
    }

    private companion object {
        const val TEXT = "press.keys.text"
        const val PRIMARY = "press.keys.primary"
        const val INSET = 24
        const val INTERIOR_DP = 4f
        val PRESS_KEYS = listOf(Key.Enter, Key.DirectionCenter, Key.Spacebar)
    }
}
