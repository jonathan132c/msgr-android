package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.5-ANDROID AC1 / AC5 / AC6 (and AC2's label): the recording controller on a pinned clock. Timer expiry, an
 * explicit stop, a hold's release and ON_STOP are four distinct stop reasons, each asserted apart.
 */
class RecordingControllerTest {
    private var now = 1_000L
    private val controller = RecordingController { now }

    @Test
    fun `two taps in Video mode start and stop one recording`() {
        assertTrue(controller.start(RecordingTrigger.TAP, audio = true), "first tap starts")
        now += 7_000

        val stopped = controller.tapStop()

        assertEquals(Recording.Stopped(StopReason.TAP, 7_000), stopped, "second tap stops, clip kept")
        assertEquals(1, controller.outputs, "outputs")
        assertFalse(controller.recording, "recording after stop")
    }

    @Test
    fun `a second start while recording is refused and opens no output`() {
        controller.start(RecordingTrigger.TAP, audio = true)

        assertFalse(controller.start(RecordingTrigger.HOLD, audio = true), "second start")
        assertEquals(1, controller.outputs, "outputs")
    }

    @Test
    fun `at 59,999 ms it still records, at 60 s it stops by itself for the limit, not a tap`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now += 59_999
        assertNull(controller.tick(), "tick at 59,999 ms")
        assertTrue(controller.recording, "recording at 59,999 ms")

        now += 1
        val stopped = controller.tick()

        assertEquals(Recording.Stopped(StopReason.LIMIT, 60_000), stopped, "auto stop at 60 s")
        assertEquals(controller.state, stopped, "state")
    }

    @Test
    fun `a late tick past the limit still stops at the limit's length`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now += 61_500

        assertEquals(Recording.Stopped(StopReason.LIMIT, 60_000), controller.tick(), "late tick")
        assertEquals(60_000L, (controller.state as Recording.Stopped).elapsedMs, "elapsed capped")
    }

    @Test
    fun `releasing a Photo-mode hold stops for the release and keeps the hold's clip`() {
        controller.start(RecordingTrigger.HOLD, audio = true)
        now += 2_400

        assertEquals(Recording.Stopped(StopReason.HOLD_RELEASE, 2_400), controller.release(), "release")
    }

    @Test
    fun `ON_STOP while recording stops for the lifecycle and keeps the segment`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now += 3_000

        val stopped = controller.onLifecycleStop()

        assertEquals(Recording.Stopped(StopReason.LIFECYCLE, 3_000), stopped, "lifecycle stop")
        assertEquals(1, controller.outputs, "outputs")
    }

    @Test
    fun `ON_STOP while idle changes nothing`() {
        assertNull(controller.onLifecycleStop(), "lifecycle stop while idle")
        assertEquals(Recording.Idle, controller.state, "state")
        assertEquals(emptyList<RecordingAnnouncement>(), controller.announcements, "announcements")
    }

    @Test
    fun `a mid-recording flip keeps recording into the same single output`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now += 4_000

        assertTrue(controller.onFlip(), "still recording at the flip")
        assertTrue(controller.recording, "recording after the flip")
        now += 3_000
        val stopped = controller.tapStop()

        assertEquals(Recording.Stopped(StopReason.TAP, 7_000), stopped, "one clip across the flip")
        assertEquals(1, controller.outputs, "outputs across the flip")
        assertEquals(1, controller.announcements.count { it == RecordingAnnouncement.STOPPED }, "stops")
    }

    @Test
    fun `audio refused records silently`() {
        controller.start(RecordingTrigger.TAP, audio = false)

        assertEquals(false, (controller.state as Recording.Active).audio, "audio")
    }

    @Test
    fun `the timer label reads elapsed over the one-minute limit`() {
        assertEquals("00:00 / 01:00", RecordingTimer.label(0), "0 s")
        assertEquals("00:07 / 01:00", RecordingTimer.label(7_999), "7 s")
        assertEquals("00:59 / 01:00", RecordingTimer.label(59_999), "59 s")
        assertEquals("01:00 / 01:00", RecordingTimer.label(60_000), "60 s")
        assertEquals("01:00 / 01:00", RecordingTimer.label(75_000), "capped")
    }

    @Test
    fun `elapsed at 7 s on the clock is 7,000 ms`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now += 7_000

        assertEquals(7_000L, controller.elapsed(), "elapsed")
        assertEquals("00:07 / 01:00", RecordingTimer.label(controller.elapsed()), "label")
    }

    @Test
    fun `the next tick is due at the next whole second`() {
        assertNull(controller.untilNextTick(), "idle")
        controller.start(RecordingTrigger.TAP, audio = true)
        now += 7_250

        assertEquals(750L, controller.untilNextTick(), "until the next second")
    }

    @Test
    fun `the recorder spec is at most FHD at 10 Mbit per second`() {
        assertEquals("FHD", VideoSpec.MAX_QUALITY, "quality ceiling")
        assertEquals(1080, VideoSpec.MAX_HEIGHT, "height ceiling")
        assertTrue(VideoSpec.TARGET_BITRATE <= 10_000_000, "target bitrate ${VideoSpec.TARGET_BITRATE}")
        assertTrue(VideoSpec.admits(1080, 10_000_000), "1080p at 10 Mbit/s")
        assertFalse(VideoSpec.admits(1080, 10_000_001), "one bit/s over")
        assertFalse(VideoSpec.admits(2160, 10_000_000), "4K")
        assertEquals(60_000L, VideoSpec.LIMIT_MS, "limit")
    }

    @Test
    fun `dragging up while holding doubles the zoom every doubling distance, never below the start`() {
        assertEquals(1f, HoldZoom.ratio(1f, 0f, 100f), "no drag")
        assertEquals(1f, HoldZoom.ratio(1f, -50f, 100f), "dragged down")
        assertEquals(2f, HoldZoom.ratio(1f, 100f, 100f), 0.0001f, "one doubling")
        assertEquals(4f, HoldZoom.ratio(1f, 200f, 100f), 0.0001f, "two doublings")
    }
}
