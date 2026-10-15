package app.msgr.core.calls

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-8.2-ANDROID: "speaking" = audio level above the threshold for 300 ms, on a pinned clock. */
class SpeakingDetectorTest {
    private var now = 0L
    private val detector = SpeakingDetector({ now })

    @Test
    fun `speaking shows only after 300 ms above the threshold`() {
        assertFalse(detector.onLevel(0.4), "speaking at the first loud sample")
        now += 299
        assertFalse(detector.onLevel(0.4), "speaking after 299 ms")
        now += 1
        assertTrue(detector.onLevel(0.4), "not speaking after 300 ms")
    }

    @Test
    fun `a dip below the threshold resets the hold`() {
        detector.onLevel(0.4)
        now += 200
        assertFalse(detector.onLevel(0.01), "speaking during a dip")
        now += 1
        detector.onLevel(0.4)
        now += 299
        assertFalse(detector.onLevel(0.4), "the hold counted from before the dip")
        now += 1
        assertTrue(detector.onLevel(0.4), "not speaking 300 ms after the dip")
        assertTrue(detector.speaking, "speaking flag")
    }

    @Test
    fun `quiet audio is never speaking`() {
        repeat(10) {
            assertFalse(detector.onLevel(SpeakingDetector.THRESHOLD), "the threshold itself counted as speaking")
            now += 100
        }
    }
}
