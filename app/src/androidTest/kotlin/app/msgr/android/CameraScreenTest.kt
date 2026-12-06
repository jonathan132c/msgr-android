package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraAccess
import app.msgr.android.ui.camera.CameraActions
import app.msgr.android.ui.camera.CameraScreen
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.CameraUi
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CameraState
import app.msgr.core.camera.FocusPoint
import app.msgr.core.camera.ZoomPills
import app.msgr.core.camera.ZoomRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * MSGR-31.3-ANDROID AC9 (and AC7's on-screen half) over the stateless CameraScreen: every listed description and its
 * measured >= 44dp box; then, as separate measured assertions, the 188dp control area (grown, with the status chip, at
 * font scale 2 on a 320dp phone so neither the hint nor the status line is clipped), the status line's polite live
 * region, the grid overlay toggle, the tablet sheet's end-edge control area, and the focus square's 1 s expiry vs the
 * long-press lock on the test clock. MSGR-11.221-ANDROID: a viewfinder with no live camera claims no focus gesture,
 * and a disabled shutter (camera refused, photo being taken) is drawn dimmed, measured on its captured pixels.
 */
@RunWith(AndroidJUnit4::class)
class CameraScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var ui by mutableStateOf(CameraUi(CameraState.initial(), ZoomPills.of(ZoomRange(0.5f, 8f))))
    private val focuses = CopyOnWriteArrayList<Boolean>()

    private val actions =
        object : CameraActions {
            override fun onClose() = Unit

            override fun onCycleFlash() {
                ui = ui.copy(state = ui.state.cycleFlash())
            }

            override fun onToggleGrid() {
                ui = ui.copy(state = ui.state.toggleGrid())
            }

            override fun onZoom(ratio: Float) {
                ui = ui.copy(state = ui.state.zoomTo(ratio, ZoomRange(0.5f, 8f)))
            }

            override fun onPickPhoto() = Unit

            override fun onShutter() = Unit

            override fun onFlip() = Unit

            override fun onFocus(
                point: FocusPoint,
                lock: Boolean,
            ) {
                focuses += lock
            }

            override fun onOpenSettings() = Unit
        }

    private fun show(
        size: DpSize? = null,
        fontScale: Float? = null,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            val scaled = if (fontScale == null) density else Density(density.density, fontScale)
            CompositionLocalProvider(LocalDensity provides scaled) {
                MsgrTheme {
                    val modifier = if (size == null) Modifier else Modifier.requiredSize(size)
                    Box(modifier) { CameraScreen(ui, actions, clock = { compose.mainClock.currentTime }) }
                }
            }
        }
    }

    @Test
    fun atFontScaleTwoOnANarrowPhoneTheHintAndStatusGrowInsteadOfClipping() {
        show(DpSize(320.dp, 640.dp), fontScale = 2f)
        val screen = compose.onNode(hasTestTag(CameraTags.SCREEN)).getUnclippedBoundsInRoot()
        val area = compose.onNode(hasTestTag(CameraTags.CONTROL_AREA)).getUnclippedBoundsInRoot()
        val hint = compose.onNode(hasText("Tap for a photo, hold for video")).getUnclippedBoundsInRoot()
        val status = compose.onNode(described("Nothing is saved until you send")).getUnclippedBoundsInRoot()

        val tolerance = DP_TOLERANCE.dp
        assertTrue("control area grew past 188dp: ${area.height}", area.height.value > 188f)
        assertTrue(
            "hint ${hint.top}..${hint.bottom} inside the control area ${area.top}..${area.bottom}",
            hint.top >= area.top && hint.bottom <= area.bottom + tolerance,
        )
        assertTrue("control area ${area.bottom} on screen ${screen.bottom}", area.bottom <= screen.bottom + tolerance)
        assertTrue("status chip grew past 30dp: ${status.height}", status.height.value > 30f)
        assertTrue(
            "status chip ${status.left}..${status.right} within the screen's 12dp sides",
            status.left >= screen.left + 12.dp - tolerance && status.right <= screen.right - 12.dp + tolerance,
        )
    }

    @Test
    fun everyControlCarriesItsDescriptionAndIsAtLeast44dp() {
        show()
        listOf(
            "Close camera",
            "Flash Auto (tap to change)",
            "Show grid",
            "Zoom 0.5×",
            "Zoom 1×",
            "Zoom 2×",
            "Photo",
            "Video",
            "Choose from your photos",
            "Take photo",
            "Switch to front camera",
        ).forEach { description ->
            compose.onNode(described(description))
                .assertWidthIsAtLeast(44.dp)
                .assertHeightIsAtLeast(44.dp)
        }
    }

    @Test
    fun flashCyclesItsWordAndDescription() {
        show()
        compose.onNode(described("Flash Auto (tap to change)")).performClick()
        compose.onNode(described("Flash On (tap to change)")).performClick()
        compose.onNode(described("Flash Off (tap to change)")).assertExists()
    }

    @Test
    fun aOneToFourRangeDrawsNoHalfPill() {
        ui = ui.copy(zoomStops = ZoomPills.of(ZoomRange(1.0f, 4.0f)))
        show()
        compose.onNode(described("Zoom 1×")).assertExists()
        compose.onNode(described("Zoom 2×")).assertExists()
        compose.onNode(described("Zoom 0.5×")).assertDoesNotExist()
    }

    @Test
    fun theControlAreaMeasures188dp() {
        show()
        val area = compose.onNode(hasTestTag(CameraTags.CONTROL_AREA)).getUnclippedBoundsInRoot()
        assertEquals("control area height (dp)", 188f, (area.bottom - area.top).value, DP_TOLERANCE)
    }

    @Test
    fun theStatusLineIsAPoliteLiveRegion() {
        show()
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNode(described("Nothing is saved until you send") and polite).assertExists()
    }

    @Test
    fun theGridButtonTogglesTheOverlay() {
        show()
        compose.onNode(hasTestTag(CameraTags.GRID)).assertDoesNotExist()

        compose.onNode(described("Show grid")).performClick()
        compose.onNode(hasTestTag(CameraTags.GRID)).assertExists()
        compose.onNode(described("Hide grid")).performClick()
        compose.onNode(hasTestTag(CameraTags.GRID)).assertDoesNotExist()
    }

    @Test
    fun aTabletInLandscapeMovesTheControlAreaToTheEndEdge() {
        show(DpSize(960.dp, 600.dp))
        val screen = compose.onNode(hasTestTag(CameraTags.SCREEN)).getUnclippedBoundsInRoot()
        val area = compose.onNode(hasTestTag(CameraTags.CONTROL_AREA)).getUnclippedBoundsInRoot()
        val viewfinder = compose.onNode(hasTestTag(CameraTags.VIEWFINDER)).getUnclippedBoundsInRoot()

        assertEquals("control area width (dp)", 188f, (area.right - area.left).value, DP_TOLERANCE)
        assertEquals("control area at the sheet's end edge", (screen.right - 32.dp).value, area.right.value, DP_TOLERANCE)
        assertTrue("viewfinder ends where the control area starts", abs((viewfinder.right - area.left).value) < DP_TOLERANCE)
        assertTrue("the sheet is landscape: wider viewfinder than tall", viewfinder.right - viewfinder.left > viewfinder.bottom - viewfinder.top)
    }

    @Test
    fun aTapShowsTheFocusSquareForOneSecond() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasTestTag(CameraTags.VIEWFINDER)).performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNode(hasTestTag(CameraTags.FOCUS)).assertExists()

        compose.mainClock.advanceTimeBy(SHOWN_BEFORE_MS)
        compose.onNode(hasTestTag(CameraTags.FOCUS)).assertExists()
        compose.mainClock.advanceTimeBy(GONE_AFTER_MS - SHOWN_BEFORE_MS)
        compose.onNode(hasTestTag(CameraTags.FOCUS)).assertDoesNotExist()
        assertEquals("metering requests (lock?)", listOf(false), focuses)
    }

    @Test
    fun aLongPressLocksTheFocusSquareUntilTheNextTap() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasTestTag(CameraTags.VIEWFINDER)).performTouchInput { longClick(center) }
        compose.mainClock.advanceTimeByFrame()

        compose.mainClock.advanceTimeBy(LOCK_HELD_MS)
        compose.onNode(hasTestTag(CameraTags.FOCUS)).assertExists()
        assertEquals("metering requests (lock?)", listOf(true), focuses)
    }

    @Test
    fun aViewfinderWithNoLiveCameraClaimsNoFocusGesture() {
        ui = ui.copy(access = CameraAccess.Denied)
        show()
        val refused = viewfinderDescription()
        assertFalse("refused camera's viewfinder description: $refused", refused.contains("Tap to focus"))
        assertEquals("refused camera's viewfinder description", "Viewfinder.", refused)

        compose.runOnIdle { ui = ui.copy(access = CameraAccess.Granted) }
        assertEquals(
            "live camera's viewfinder description",
            "Viewfinder. Tap to focus, hold to lock focus.",
            viewfinderDescription(),
        )
    }

    @Test
    fun aDisabledShutterIsDrawnDimmedAndRefusesTaps() {
        show()
        val live = shutterPixels()
        assertTrue("live ring ${hex(live.first)} is white", sameColor(live.first, WHITE))
        assertTrue("live disc ${hex(live.second)} is white", sameColor(live.second, WHITE))

        listOf(
            "camera refused" to ui.copy(access = CameraAccess.Denied),
            "photo being taken" to ui.copy(capturing = true),
        ).forEach { (what, state) ->
            compose.runOnIdle { ui = state }
            compose.onNode(described("Take photo")).assertIsNotEnabled()
            val (ring, disc) = shutterPixels()
            assertTrue("$what: ring ${hex(ring)} dimmed below half white", channel(ring) < HALF_WHITE)
            assertTrue("$what: disc ${hex(disc)} dimmed below half white", channel(disc) < HALF_WHITE)
            assertTrue("$what: ring ${hex(ring)} still drawn over black", channel(ring) > 0)
        }
    }

    private fun viewfinderDescription(): String = compose.onNode(hasTestTag(CameraTags.VIEWFINDER))
        .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()

    /** The shutter's ring pixel (top centre, mid-border) and its disc pixel (centre), from its captured image. */
    private fun shutterPixels(): Pair<Int, Int> {
        val image = compose.onNode(described("Take photo")).captureToImage().asAndroidBitmap()
        val ringY = with(compose.density) { (RING_DP / 2).dp.roundToPx() }
        return image.getPixel(image.width / 2, ringY) to image.getPixel(image.width / 2, image.height / 2)
    }

    /** The red channel: the shutter is drawn white (or white faded over black), so one channel says how bright. */
    private fun channel(argb: Int): Int = argb shr RED_SHIFT and BYTE

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val HALF_WHITE = 0x80
        const val RING_DP = 4
        const val RED_SHIFT = 16
        const val BYTE = 0xFF
        const val DP_TOLERANCE = 0.5f
        const val SHOWN_BEFORE_MS = 900L
        const val GONE_AFTER_MS = 1_100L
        const val LOCK_HELD_MS = 5_000L
    }
}
