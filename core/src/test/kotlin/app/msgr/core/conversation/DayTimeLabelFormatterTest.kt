package app.msgr.core.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** MSGR-34.1-ANDROID AC2: the day-and-time label, on a clock pinned to 2026-12-10 15:00. */
class DayTimeLabelFormatterTest {
    private fun millis(
        local: LocalDateTime,
        zone: ZoneId = ZoneOffset.UTC,
    ): Long = local.atZone(zone).toInstant().toEpochMilli()

    private val now = millis(LocalDateTime.of(2026, 12, 10, 15, 0))
    private val formatter = DayTimeLabelFormatter({ now }, ZoneOffset.UTC, Locale.UK)

    private fun label(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): String = formatter.format(millis(LocalDateTime.of(year, month, day, hour, minute)))

    @Test
    fun `the same day reads Today with the time`() {
        assertEquals("Today · 14:02", label(2026, 12, 10, 14, 2))
    }

    @Test
    fun `the day before reads Yesterday with the time`() {
        assertEquals("Yesterday · 23:30", label(2026, 12, 9, 23, 30))
    }

    @Test
    fun `three days ago reads its weekday`() {
        assertEquals("Monday · 14:02", label(2026, 12, 7, 14, 2))
    }

    @Test
    fun `six days ago is still a weekday`() {
        assertEquals("Friday · 14:02", label(2026, 12, 4, 14, 2))
    }

    @Test
    fun `seven days ago reads the weekday and date without a leading zero`() {
        assertEquals("Thursday, Dec 3 · 14:02", label(2026, 12, 3, 14, 2))
    }

    @Test
    fun `an earlier year adds the year`() {
        assertEquals("Saturday, Dec 6, 2025 · 14:02", label(2025, 12, 6, 14, 2))
    }

    @Test
    fun `a September date reads the three-letter Sep, not en-GB's Sept`() {
        val thisYear = label(2026, 9, 6, 14, 2)
        assertEquals("Sunday, Sep 6 · 14:02", thisYear, "a September date this year formatted as $thisYear")
        val priorYear = label(2025, 9, 30, 14, 2)
        assertEquals("Tuesday, Sep 30, 2025 · 14:02", priorYear, "a September date last year formatted as $priorYear")
    }

    @Test
    fun `a future date reads as its full date`() {
        assertEquals("Saturday, Dec 12 · 09:05", label(2026, 12, 12, 9, 5))
        assertEquals("Friday, Jan 1, 2027 · 09:05", label(2027, 1, 1, 9, 5))
    }

    @Test
    fun `days are counted on the local calendar of the zone`() {
        val zone = ZoneId.of("Asia/Tokyo")
        val tokyo = DayTimeLabelFormatter({ millis(LocalDateTime.of(2026, 12, 10, 0, 10), zone) }, zone, Locale.UK)
        assertEquals("Yesterday · 23:30", tokyo.format(millis(LocalDateTime.of(2026, 12, 9, 23, 30), zone)))
        assertEquals("Today · 00:05", tokyo.format(millis(LocalDateTime.of(2026, 12, 10, 0, 5), zone)))
    }
}
