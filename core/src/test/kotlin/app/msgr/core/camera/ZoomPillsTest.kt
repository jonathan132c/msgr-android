package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-31.3-ANDROID AC7: the device's zoom range decides which of the artboard's .5 / 1× / 2 pills exist. */
class ZoomPillsTest {
    private fun labels(range: ZoomRange) = ZoomPills.of(range).map { it.label }

    @Test
    fun `a 1,0 to 4,0 range has no 0,5 pill`() {
        assertEquals(listOf("1×", "2"), labels(ZoomRange(1.0f, 4.0f)), "pills for 1.0-4.0")
    }

    @Test
    fun `an ultra-wide range shows all three stops in artboard order`() {
        assertEquals(listOf(".5", "1×", "2"), labels(ZoomRange(0.5f, 10f)), "pills for 0.5-10")
    }

    @Test
    fun `a minimum above 0,5 hides the 0,5 pill and a maximum under 2 hides the 2 pill`() {
        assertEquals(listOf("1×", "2"), labels(ZoomRange(0.6f, 4.0f)), "pills for 0.6-4.0")
        assertEquals(listOf("1×"), labels(ZoomRange(1.0f, 1.9f)), "pills for 1.0-1.9")
    }

    @Test
    fun `a range reported a hair off a stop still offers that stop`() {
        assertEquals(listOf(".5", "1×", "2"), labels(ZoomRange(0.50001f, 1.99999f)), "float noise at the edges")
    }

    @Test
    fun `the pill nearest the current ratio is the checked one`() {
        val stops = ZoomPills.of(ZoomRange(0.5f, 8f))

        assertEquals("1×", ZoomPills.selected(stops, 1.0f)?.label, "at 1.0")
        assertEquals("2", ZoomPills.selected(stops, 1.7f)?.label, "pinched to 1.7")
        assertEquals(".5", ZoomPills.selected(stops, 0.6f)?.label, "pinched to 0.6")
        assertEquals(null, ZoomPills.selected(emptyList(), 1.0f), "no stops")
    }

    @Test
    fun `each stop's spoken name carries the multiplication sign`() {
        assertEquals(listOf("0.5×", "1×", "2×"), ZoomPills.STOPS.map { it.spoken }, "spoken names")
    }

    @Test
    fun `pinching clamps the ratio into the device range`() {
        val range = ZoomRange(1.0f, 4.0f)

        assertEquals(1.0f, range.clamp(0.3f), "below the minimum")
        assertEquals(4.0f, range.clamp(9f), "above the maximum")
        assertEquals(2.5f, range.clamp(2.5f), "inside")
    }
}
