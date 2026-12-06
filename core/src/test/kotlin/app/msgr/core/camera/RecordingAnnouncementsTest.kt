package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-31.5-ANDROID AC7: the live region's announcement sequence on a pinned clock — Recording started, "10 seconds
 * left" exactly once from 00:50 (not at 49,999 ms), Recording stopped, for an explicit stop and for the limit.
 */
class RecordingAnnouncementsTest {
    private var now = 0L
    private val controller = RecordingController { now }

    @Test
    fun `a start announces Recording started once`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        controller.tick()

        assertEquals(listOf(RecordingAnnouncement.STARTED), controller.announcements, "after start")
        assertEquals(RecordingAnnouncement.STARTED, controller.latest, "latest")
    }

    @Test
    fun `10 seconds left is announced at 50 s, not at 49,999 ms, and only once`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now = 49_999
        controller.tick()
        assertEquals(listOf(RecordingAnnouncement.STARTED), controller.announcements, "at 49,999 ms")

        now = 50_000
        controller.tick()
        now = 50_001
        controller.tick()
        now = 55_000
        controller.tick()

        assertEquals(
            listOf(RecordingAnnouncement.STARTED, RecordingAnnouncement.TEN_SECONDS_LEFT),
            controller.announcements,
            "from 50 s",
        )
    }

    @Test
    fun `an explicit stop announces Recording stopped`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now = 7_000
        controller.tick()
        controller.tapStop()

        assertEquals(
            listOf(RecordingAnnouncement.STARTED, RecordingAnnouncement.STOPPED),
            controller.announcements,
            "explicit stop",
        )
    }

    @Test
    fun `the one-minute limit announces all three in order`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now = 50_000
        controller.tick()
        now = 60_000
        controller.tick()

        assertEquals(
            listOf(
                RecordingAnnouncement.STARTED,
                RecordingAnnouncement.TEN_SECONDS_LEFT,
                RecordingAnnouncement.STOPPED,
            ),
            controller.announcements,
            "limit",
        )
    }

    @Test
    fun `a second recording announces its own warning again`() {
        controller.start(RecordingTrigger.TAP, audio = true)
        now = 50_000
        controller.tick()
        controller.tapStop()
        controller.start(RecordingTrigger.TAP, audio = true)
        now = 100_000
        controller.tick()

        assertEquals(2, controller.announcements.count { it == RecordingAnnouncement.TEN_SECONDS_LEFT }, "warnings")
    }
}
