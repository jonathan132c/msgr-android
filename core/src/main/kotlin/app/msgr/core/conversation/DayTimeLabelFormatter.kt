package app.msgr.core.conversation

import app.msgr.core.chatlist.CalendarDays
import app.msgr.core.chatlist.DayDistance
import app.msgr.core.chatlist.SHORT_MONTHS
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.TextStyle
import java.time.temporal.ChronoField
import java.util.Locale

/**
 * The label above a message that follows a long pause (MSGR-34.1-ANDROID): "Today · 14:02", "Yesterday · 23:30",
 * "Monday · 14:02" for two to six days ago, "Thursday, Dec 3 · 14:02" from seven days on, and "Saturday, Dec 6, 2025 ·
 * 14:02" before this year. Days are counted by [CalendarDays], the same local-calendar rule as the chat list's time
 * column (MSGR-34.5), in the injected [zone]; [clock] and [locale] are injected so a JVM test pins the output.
 */
class DayTimeLabelFormatter(
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    private val locale: Locale = Locale.UK,
) {
    private val days = CalendarDays(clock, zone, locale)
    private val time = DateTimeFormatter.ofPattern("HH:mm", locale)
    private val dateThisYear = dateFormatter(" d")
    private val dateOtherYear = dateFormatter(" d, yyyy")

    // The month is the chat list's fixed table, not locale data: en-GB renders September as "Sept" (MSGR-11.245).
    private fun dateFormatter(rest: String): DateTimeFormatter = DateTimeFormatterBuilder()
        .appendPattern("EEEE, ")
        .appendText(ChronoField.MONTH_OF_YEAR, SHORT_MONTHS)
        .appendPattern(rest)
        .toFormatter(locale)

    /** The label for a message sent at [epochMillis]. */
    fun format(epochMillis: Long): String {
        val day = days.classify(epochMillis)
        val moment = days.local(epochMillis)
        val date =
            when (day.distance) {
                DayDistance.SameDay -> TODAY
                DayDistance.PreviousDay -> YESTERDAY
                DayDistance.TwoToSixDaysAgo -> moment.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                // A sender's clock ahead of ours (Later) has no relative word, so it reads as its full date.
                DayDistance.SevenOrMoreDaysAgo, DayDistance.Later ->
                    moment.format(if (day.inCurrentYear) dateThisYear else dateOtherYear)
            }
        return date + ConversationFormat.SEPARATOR + time.format(moment)
    }

    private companion object {
        const val TODAY = "Today"
        const val YESTERDAY = "Yesterday"
    }
}
