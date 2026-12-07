package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.camera.CameraActions
import app.msgr.android.ui.camera.CameraScreen
import app.msgr.android.ui.camera.CameraShutter
import app.msgr.android.ui.camera.CameraStyle
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.CameraUi
import app.msgr.android.ui.camera.RecordingUi
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CameraState
import app.msgr.core.camera.CaptureMode
import app.msgr.core.camera.FocusPoint
import app.msgr.core.camera.RecordingController
import app.msgr.core.camera.RecordingTrigger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-31.5-ANDROID AC2 and AC7's on-screen half over the stateless CameraScreen: recording at 7 s on a pinned
 * controller clock reads "00:07 / 01:00" and "Tap to stop. Up to 1 minute.", the shutter is "Stop recording", the
 * status line is a polite live region announcing "Recording started"; idle Video mode reads "Tap to record" with no
 * timer; a refused microphone shows "Recording without sound"; the Video pill reports its mode; and with Remove
 * animations on (animator scale 0) the shutter's recording shape is drawn on the very next frame and the dot is still.
 * MSGR-11.224-ANDROID over CameraShutter alone: a keyboard / D-pad user can focus the shutter and take a photo with
 * D-pad centre or Enter (a disabled one takes no focus), and a Photo-mode press cancelled by the shutter turning off
 * leaves the disc at rest, measured by pixel, not stuck shrunk.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CameraRecordingScreenTest {
    private val compose = createComposeRule()
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(scale).around(compose)

    private val video = CameraState.initial().withMode(CaptureMode.VIDEO)
    private var ui by mutableStateOf(CameraUi(video))
    private val modes = CopyOnWriteArrayList<CaptureMode>()

    private val actions =
        object : CameraActions {
            override fun onClose() = Unit

            override fun onCycleFlash() = Unit

            override fun onToggleGrid() = Unit

            override fun onZoom(ratio: Float) = Unit

            override fun onPickPhoto() = Unit

            override fun onShutter() = Unit

            override fun onFlip() = Unit

            override fun onFocus(
                point: FocusPoint,
                lock: Boolean,
            ) = Unit

            override fun onOpenSettings() = Unit

            override fun onMode(mode: CaptureMode) {
                modes += mode
            }
        }

    private var shutterEnabled by mutableStateOf(true)
    private val shutters = AtomicInteger()
    private var inputModes: InputModeManager? = null

    private val counting =
        object : CameraActions by actions {
            override fun onShutter() {
                shutters.incrementAndGet()
            }
        }

    private fun show() {
        compose.setContent { MsgrTheme { CameraScreen(ui, actions, clock = { compose.mainClock.currentTime }) } }
    }

    /** The Photo-mode shutter alone on a black backdrop, motion off, enabled by [shutterEnabled]. */
    private fun showShutter() {
        compose.setContent {
            inputModes = LocalInputModeManager.current
            MsgrTheme {
                Box(Modifier.background(Color.Black).padding(BACKDROP.dp)) {
                    CameraShutter(
                        CameraUi(CameraState.initial()),
                        counting,
                        CameraStyle(motion = false, indication = null),
                        enabled = shutterEnabled,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /**
     * A keyboard user's input mode, as after a hardware key press. Best effort: the view refuses it while nothing on
     * screen can take focus (a disabled shutter), which is what the focus assertions then report.
     */
    private fun keyboardMode() {
        compose.runOnIdle { checkNotNull(inputModes).requestInputMode(InputMode.Keyboard) }
        compose.waitForIdle()
    }

    /** Touch mode is device-wide: back into it, so the next suite's controls do not start out focused. */
    @After
    fun restoreTouchMode() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    /** The recording state at [elapsedMs] on a pinned clock, read from :core's controller as the route does. */
    private fun recordingAt(
        elapsedMs: Long,
        audio: Boolean = true,
    ): RecordingUi {
        var now = 0L
        val controller = RecordingController { now }
        controller.start(RecordingTrigger.TAP, audio)
        now = elapsedMs
        controller.tick()
        return RecordingUi(controller.elapsed(), audio, controller.latest)
    }

    @Test
    fun recordingAtSevenSecondsReadsTheTimerHintAndStopRecording() {
        ui = CameraUi(video, recording = recordingAt(7_000))
        show()

        compose.onNode(hasTestTag(CameraTags.RECORDING_TIMER)).assertTextEquals("00:07 / 01:00")
        compose.onNode(hasTestTag(CameraTags.HINT)).assertTextEquals("Tap to stop. Up to 1 minute.")
        compose.onNode(described("Stop recording")).assertExists()
        compose.onNode(hasTestTag(CameraTags.STATUS))
            .assert(described("Recording started"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNode(hasTestTag(CameraTags.RECORDING_DOT)).assertExists()
        compose.onNode(hasTestTag(CameraTags.RECORDING_NO_SOUND)).assertDoesNotExist()
    }

    @Test
    fun idleVideoModeReadsTapToRecordWithNoTimer() {
        show()

        compose.onNode(hasTestTag(CameraTags.HINT)).assertTextEquals("Tap to record")
        compose.onNode(described("Start recording")).assertExists()
        compose.onNode(hasTestTag(CameraTags.RECORDING_TIMER)).assertDoesNotExist()
        compose.onNode(described("Nothing is saved until you send")).assertExists()
    }

    @Test
    fun aRecordingWithoutTheMicrophoneSaysRecordingWithoutSound() {
        ui = CameraUi(video, recording = recordingAt(2_000, audio = false))
        show()

        compose.onNode(hasTestTag(CameraTags.RECORDING_NO_SOUND)).assertTextEquals("Recording without sound")
        compose.onNode(hasTestTag(CameraTags.STATUS)).assert(described("Recording started. Recording without sound"))
    }

    @Test
    fun tenSecondsLeftIsWhatTheLiveRegionCarriesFromFiftySeconds() {
        ui = CameraUi(video, recording = recordingAt(50_000))
        show()

        compose.onNode(hasTestTag(CameraTags.STATUS)).assert(described("10 seconds left"))
        compose.onNode(hasTestTag(CameraTags.RECORDING_TIMER)).assertTextEquals("00:50 / 01:00")
    }

    @Test
    fun thePhotoPillReportsItsMode() {
        show()

        compose.onNode(described("Photo")).performClick()

        assertEquals("modes asked", listOf(CaptureMode.PHOTO), modes.toList())
    }

    @Test
    fun withRemoveAnimationsTheShutterTakesTheRecordingShapeOnTheNextFrameAndTheDotIsStill() {
        scale.set("0")
        show()
        compose.waitForIdle()
        val offsetPx = with(compose.density) { SAMPLE_OFFSET.dp.toPx() }.toInt()
        assertTrue("idle disc is the warn fade at 17dp", isWarn(shutterSample(offsetPx)))

        compose.mainClock.autoAdvance = false
        ui = CameraUi(video, recording = recordingAt(1_000))
        compose.mainClock.advanceTimeByFrame()

        val after = shutterSample(offsetPx)
        assertTrue("recording square is 30dp: 17dp out is no longer warn, got $after", !isWarn(after))
        val dotFirst = dotCentre()
        compose.mainClock.advanceTimeBy(HALF_PULSE_MS)
        assertEquals("the dot does not pulse", dotFirst, dotCentre())
    }

    @Test
    fun aFocusedShutterTakesOnePhotoPerDpadCentreOrEnterPress() {
        showShutter()
        keyboardMode()
        val shutter = compose.onNode(hasTestTag(CameraTags.SHUTTER))

        shutter.requestFocus()
        compose.waitForIdle()
        shutter.assertIsFocused()
        shutter.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals("photos after one D-pad centre press", 1, shutters.get())
        shutter.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals("photos after one Enter press", 2, shutters.get())
    }

    @Test
    fun aDisabledShutterTakesNoFocus() {
        shutterEnabled = false
        showShutter()
        keyboardMode()

        compose.onNode(hasTestTag(CameraTags.SHUTTER))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.RequestFocus))
        assertEquals("photos taken by a disabled shutter", 0, shutters.get())
    }

    @Test
    fun aPhotoPressCancelledByTheShutterTurningOffLeavesTheDiscAtRest() {
        showShutter()
        val offsetPx = with(compose.density) { PRESS_SAMPLE_OFFSET.dp.toPx() }.toInt()
        val resting = shutterSample(offsetPx)
        assertTrue("resting 66dp disc is white 31dp out, got $resting", resting.red > INK_MIN)
        val shutter = compose.onNode(hasTestTag(CameraTags.SHUTTER))

        shutter.performTouchInput { down(center) }
        compose.waitForIdle()
        val pressed = shutterSample(offsetPx)
        assertTrue("pressed 58dp disc leaves 31dp out black, got $pressed", pressed.red < DARK_MAX)

        // Turning the shutter off re-keys its pointerInput, cancelling the held gesture mid-press.
        shutterEnabled = false
        compose.waitForIdle()
        val after = shutterSample(offsetPx)
        assertTrue("disc back at rest (dimmed white) 31dp out, got $after", after.red > DIMMED_INK_MIN)
        shutter.performTouchInput { up() }
    }

    private fun shutterSample(offsetPx: Int): Color {
        val pixels = compose.onNode(hasTestTag(CameraTags.SHUTTER)).captureToImage().toPixelMap()
        return pixels[pixels.width / 2 + offsetPx, pixels.height / 2]
    }

    private fun dotCentre(): Color {
        val pixels = compose.onNode(hasTestTag(CameraTags.RECORDING_DOT)).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
    }

    private fun isWarn(color: Color): Boolean = color.red > WARN_RED_MIN && color.green < WARN_OTHER_MAX

    private companion object {
        // 17dp from the centre: inside the 66dp idle disc, outside the 30dp recording square (inside the 84dp ring).
        const val SAMPLE_OFFSET = 17
        const val HALF_PULSE_MS = 600L
        const val WARN_RED_MIN = 0.5f
        const val WARN_OTHER_MAX = 0.3f

        // 31dp from the centre: inside the 66dp resting disc, outside the 58dp pressed one, inside the ring.
        const val PRESS_SAMPLE_OFFSET = 31
        const val BACKDROP = 8
        const val INK_MIN = 0.9f
        const val DARK_MAX = 0.1f

        // White at DISABLED_CONTENT_ALPHA (0.38) over black: well clear of the black backdrop.
        const val DIMMED_INK_MIN = 0.25f
    }
}
