package app.msgr.core.chatlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class CalendarDaysTest {
    private val london = ZoneId.of("Europe/London")

    private fun at(
        text: String,
        zone: ZoneId = london,
    ): Long = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    // Pinned "now": Thursday 2026-12-10 15:00 in London, so no device setting can move a bucket.
    private val days = CalendarDays(clock = { at("2026-12-10T15:00") }, zone = london, locale = Locale.UK)

    private fun distance(text: String): DayDistance = days.classify(at(text)).distance

    @Test
    fun `00 00 today is the same day`() {
        val got = distance("2026-12-10T00:00")

        assertEquals(DayDistance.SameDay, got, "2026-12-10 00:00 classified as $got")
    }

    @Test
    fun `23 59 the day before is the previous day`() {
        val got = distance("2026-12-09T23:59")

        assertEquals(DayDistance.PreviousDay, got, "2026-12-09 23:59 classified as $got")
    }

    @Test
    fun `two days ago is in the two to six day window`() {
        val got = distance("2026-12-08T12:00")

        assertEquals(DayDistance.TwoToSixDaysAgo, got, "2026-12-08 12:00 classified as $got")
    }

    @Test
    fun `six days ago is still in the two to six day window`() {
        val got = distance("2026-12-04T12:00")

        assertEquals(DayDistance.TwoToSixDaysAgo, got, "2026-12-04 12:00 classified as $got")
    }

    @Test
    fun `seven calendar days ago is seven or more even at 23 59`() {
        val got = distance("2026-12-03T23:59")

        assertEquals(DayDistance.SevenOrMoreDaysAgo, got, "2026-12-03 23:59 classified as $got")
    }

    @Test
    fun `a day in the future is later`() {
        val got = distance("2026-12-12T09:00")

        assertEquals(DayDistance.Later, got, "2026-12-12 09:00 classified as $got")
    }

    @Test
    fun `the last day of the prior year is not in the current year`() {
        val got = days.classify(at("2025-12-31T23:59")).inCurrentYear

        assertEquals(false, got, "2025-12-31 23:59 inCurrentYear was $got")
    }

    @Test
    fun `the first instant of the current year is in the current year`() {
        val got = days.classify(at("2026-01-01T00:00")).inCurrentYear

        assertEquals(true, got, "2026-01-01 00:00 inCurrentYear was $got")
    }

    @Test
    fun `calendar days count, not elapsed hours`() {
        val short = distance("2026-12-09T23:30")
        val long = distance("2026-12-03T23:30")

        assertEquals(DayDistance.PreviousDay, short, "15.5 hours ago classified as $short")
        assertEquals(DayDistance.SevenOrMoreDaysAgo, long, "6 days 15.5 hours ago classified as $long")
    }

    @Test
    fun `the injected zone decides which calendar day an instant falls on`() {
        val berlin = ZoneId.of("Europe/Berlin")
        val instant = Instant.parse("2026-12-09T23:30:00Z").toEpochMilli()
        val now = at("2026-12-10T15:00")

        val inBerlin = CalendarDays(clock = { now }, zone = berlin).classify(instant).distance
        val inLondon = CalendarDays(clock = { now }, zone = london).classify(instant).distance

        assertEquals(DayDistance.SameDay, inBerlin, "23:30Z in Berlin classified as $inBerlin")
        assertEquals(DayDistance.PreviousDay, inLondon, "23:30Z in London classified as $inLondon")
    }
}
