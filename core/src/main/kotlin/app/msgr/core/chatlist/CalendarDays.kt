package app.msgr.core.chatlist

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How many local calendar days before today a moment falls (MSGR-34.5-ANDROID). */
enum class DayDistance {
    SameDay,
    PreviousDay,
    TwoToSixDaysAgo,
    SevenOrMoreDaysAgo,

    /** A day after today's local date: a skewed sender clock. MSGR-34.1's day labels must handle it explicitly. */
    Later,
}

/** The classification of one moment: its [distance] from today and whether it is in today's calendar year. */
data class CalendarDay(
    val distance: DayDistance,
    val inCurrentYear: Boolean,
)

/**
 * The ONE local-calendar-day rule shared by the chat list's time column (MSGR-34.5) and the conversation's day-and-time
 * labels (MSGR-34.1): days are counted between local DATES in [zone], never as elapsed hours, so 23:30 yesterday is
 * "previous day" at 00:10 and a week-old message at 23:59 is still seven days ago. [clock], [zone] and [locale] are
 * injected so a JVM test pins the rule instead of whatever day and device it happens to run on. [locale] is public for
 * the formatters built on this rule; the classification itself does not read it.
 */
class CalendarDays(
    val clock: () -> Long = System::currentTimeMillis,
    val zone: ZoneId = ZoneId.systemDefault(),
    val locale: Locale = Locale.UK,
) {
    /** [epochMillis] as a moment on the local calendar of [zone]. */
    fun local(epochMillis: Long): ZonedDateTime = Instant.ofEpochMilli(epochMillis).atZone(zone)

    /** Where [epochMillis] falls relative to today's local date. */
    fun classify(epochMillis: Long): CalendarDay {
        val sent = local(epochMillis).toLocalDate()
        val today = local(clock()).toLocalDate()
        val daysAgo = ChronoUnit.DAYS.between(sent, today)
        val distance =
            when {
                daysAgo < 0L -> DayDistance.Later
                daysAgo == 0L -> DayDistance.SameDay
                daysAgo == 1L -> DayDistance.PreviousDay
                daysAgo < SEVEN_DAYS -> DayDistance.TwoToSixDaysAgo
                else -> DayDistance.SevenOrMoreDaysAgo
            }
        return CalendarDay(distance, inCurrentYear = sent.year == today.year)
    }

    private companion object {
        const val SEVEN_DAYS = 7L
    }
}
