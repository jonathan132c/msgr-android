package app.msgr.android.messaging

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.7-ANDROID review round 1: the GET /config foreground trigger runs one refresh at a time and none within the
 * freshness window after the last one that stored an answer, on a pinned clock (review round 2: a refresh that stored
 * nothing — no credential, a failed request — opened the window and held back CameraHdDefaultLaunchTest's launch).
 */
class ConfigRefreshGateTest {
    private var now = 1_000L
    private val gate = ConfigRefreshGate(WINDOW) { now }

    @Test
    fun `the first foreground starts a refresh`() {
        assertTrue(gate.tryStart(), "first start refused")
    }

    @Test
    fun `a foreground while one runs starts nothing`() {
        assertTrue(gate.tryStart(), "first start refused")
        now += WINDOW * 2

        assertFalse(gate.tryStart(), "a second refresh started while one runs")
    }

    @Test
    fun `the window after a fetched finish holds until its last ms, then admits`() {
        gate.tryStart()
        gate.finish(fetched = true)

        now += WINDOW - 1
        assertFalse(gate.tryStart(), "admitted at ${WINDOW - 1} ms after the finish")
        now += 1
        assertTrue(gate.tryStart(), "refused at $WINDOW ms after the finish")
    }

    @Test
    fun `a finish that stored nothing opens no window, so the next foreground fetches`() {
        gate.tryStart()
        gate.finish(fetched = false)

        now += 1
        assertTrue(gate.tryStart(), "a refresh with no credential or a failed request held back the next foreground")
    }

    @Test
    fun `an unfetched finish keeps the window of the last stored answer`() {
        gate.tryStart()
        gate.finish(fetched = true)
        now += WINDOW
        assertTrue(gate.tryStart(), "refused after the window")
        gate.finish(fetched = false)

        assertTrue(gate.tryStart(), "a failed refresh after the window opened a new one")
    }

    @Test
    fun `the production window is about a minute`() {
        assertTrue(MediaConfigSync.FRESH_MS in 30_000L..300_000L, "FRESH_MS ${MediaConfigSync.FRESH_MS}")
    }

    private companion object {
        const val WINDOW = 60_000L
    }
}
