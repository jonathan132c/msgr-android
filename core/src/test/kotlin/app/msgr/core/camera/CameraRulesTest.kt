package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-31.3-ANDROID: the camera's pure rules — initial state (AC1), flash cycle, screen flash, focus square. */
class CameraRulesTest {
    @Test
    fun `the camera opens on the rear lens at 1x in Photo mode with flash Auto and no grid`() {
        val state = CameraState.initial()

        assertEquals(Lens.REAR, state.lens, "lens")
        assertEquals(1.0f, state.zoomRatio, "zoom ratio")
        assertEquals(CaptureMode.PHOTO, state.mode, "mode")
        assertEquals(FlashMode.AUTO, state.flash, "flash")
        assertFalse(state.grid, "grid")
    }

    @Test
    fun `stored flash and grid choices seed the initial state, everything else stays default`() {
        val state = CameraState.initial(flash = FlashMode.OFF, grid = true)

        assertEquals(CameraState(Lens.REAR, 1.0f, CaptureMode.PHOTO, FlashMode.OFF, true), state, "seeded state")
    }

    @Test
    fun `flash cycles Auto, On, Off and back to Auto`() {
        val cycle = generateSequence(FlashMode.AUTO) { it.next() }.take(4).toList()

        assertEquals(listOf(FlashMode.AUTO, FlashMode.ON, FlashMode.OFF, FlashMode.AUTO), cycle, "flash cycle")
        assertEquals(listOf("Auto", "On", "Off"), FlashMode.entries.map { it.word }, "flash words")
    }

    @Test
    fun `a stored flash key reads back, and an unknown or missing one is Auto`() {
        FlashMode.entries.forEach { assertEquals(it, FlashMode.fromKey(it.key), "round trip ${it.key}") }
        assertEquals(FlashMode.AUTO, FlashMode.fromKey(null), "missing key")
        assertEquals(FlashMode.AUTO, FlashMode.fromKey("torch"), "unknown key")
    }

    @Test
    fun `switching mode changes only the mode, and is refused while recording (MSGR-31-5)`() {
        val start = CameraState.initial()

        assertEquals(start.copy(mode = CaptureMode.VIDEO), start.withMode(CaptureMode.VIDEO), "to Video")
        val video = start.withMode(CaptureMode.VIDEO)
        assertEquals(video, video.withMode(CaptureMode.PHOTO, recording = true), "refused while recording")
    }

    @Test
    fun `state changes are single-field updates`() {
        val start = CameraState.initial()

        assertEquals(FlashMode.ON, start.cycleFlash().flash, "cycle flash")
        assertTrue(start.toggleGrid().grid, "grid on")
        assertFalse(start.toggleGrid().toggleGrid().grid, "grid off again")
        assertEquals(Lens.FRONT, start.flip().lens, "flip to front")
        assertEquals(Lens.REAR, start.flip().flip().lens, "flip back")
        assertEquals(1.0f, start.copy(zoomRatio = 2f).flip().zoomRatio, "a flip starts the new lens at 1x")
        assertEquals(4.0f, start.zoomTo(9f, ZoomRange(1f, 4f)).zoomRatio, "zoom clamped to the range")
    }

    @Test
    fun `only the front lens uses the screen flash, On always and Auto only in low light`() {
        assertTrue(ScreenFlash.fires(Lens.FRONT, FlashMode.ON, lowLight = false), "front On")
        assertTrue(ScreenFlash.fires(Lens.FRONT, FlashMode.AUTO, lowLight = true), "front Auto, dark")
        assertFalse(ScreenFlash.fires(Lens.FRONT, FlashMode.AUTO, lowLight = false), "front Auto, bright")
        assertFalse(ScreenFlash.fires(Lens.FRONT, FlashMode.OFF, lowLight = true), "front Off")
        FlashMode.entries.forEach {
            assertFalse(ScreenFlash.fires(Lens.REAR, it, lowLight = true), "rear $it never screen-flashes")
        }
    }

    @Test
    fun `low light is a metered EV100 below five, and no reading is not low light`() {
        // f/2, 1/30 s, ISO 800: EV100 3.9, a dim room.
        assertTrue(LowLight.of(iso = 800, exposureNs = 33_333_333L, aperture = 2f), "dim room")
        // f/2, 1/60 s, ISO 100: EV100 7.9, an office.
        assertFalse(LowLight.of(iso = 100, exposureNs = 16_666_667L, aperture = 2f), "office")
        // f/2, 1/8 s, ISO 100: EV100 exactly 5, the boundary itself is not low light; ISO 101 tips it under.
        assertFalse(LowLight.of(iso = 100, exposureNs = 125_000_000L, aperture = 2f), "EV100 5.0")
        assertTrue(LowLight.of(iso = 101, exposureNs = 125_000_000L, aperture = 2f), "EV100 just under 5")
        // A missing aperture is read as f/2; a missing or zero exposure value is no reading.
        assertTrue(LowLight.of(iso = 800, exposureNs = 33_333_333L, aperture = null), "aperture defaulted")
        assertFalse(LowLight.of(iso = null, exposureNs = 33_333_333L, aperture = 2f), "no ISO")
        assertFalse(LowLight.of(iso = 800, exposureNs = null, aperture = 2f), "no exposure time")
        assertFalse(LowLight.of(iso = 0, exposureNs = 0L, aperture = 2f), "zero reading")
    }

    @Test
    fun `a tap shows the focus square for exactly one second`() {
        val point = FocusPoint(120f, 300f)
        val tapped = FocusRules.tap(point, now = 10_000L)

        assertEquals(point, FocusRules.shownAt(tapped, now = 10_999L), "999 ms after the tap")
        assertNull(FocusRules.shownAt(tapped, now = 11_000L), "1,000 ms after the tap")
        assertEquals(1_000L, FocusRules.hideAfter(tapped, now = 10_000L), "wait from the tap")
        assertEquals(0L, FocusRules.hideAfter(tapped, now = 12_000L), "already past")
    }

    @Test
    fun `a long press locks the square until the next tap, which starts a new one-second square`() {
        val locked = FocusRules.longPress(FocusPoint(10f, 20f))

        assertEquals(FocusPoint(10f, 20f), FocusRules.shownAt(locked, now = Long.MAX_VALUE), "held under the lock")
        assertNull(FocusRules.hideAfter(locked, now = 0L), "a lock never times out")
        val next = FocusRules.tap(FocusPoint(30f, 40f), now = 5_000L)
        assertEquals(FocusPoint(30f, 40f), FocusRules.shownAt(next, now = 5_500L), "the next tap's square")
        assertNull(FocusRules.shownAt(next, now = 6_000L), "and it expires again")
        assertNull(FocusRules.shownAt(Focus.Idle, now = 0L), "nothing tapped yet")
        assertNull(FocusRules.hideAfter(Focus.Idle, now = 0L), "nothing to hide")
    }
}
