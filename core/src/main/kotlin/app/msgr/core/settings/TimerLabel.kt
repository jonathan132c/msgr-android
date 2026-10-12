package app.msgr.core.settings

private const val MINUTE_S = 60L
private const val HOUR_S = 60L * MINUTE_S
private const val DAY_S = 24L * HOUR_S
private const val WEEK_S = 7L * DAY_S

/**
 * The Default timer for new chats row's value (MSGR-3.8-ANDROID): "Off" for 0, otherwise the largest whole unit that
 * divides [seconds] exactly ("1 week", "2 days", "8 hours", "5 minutes", "30 seconds"). Pure so the row's text is
 * pinned by a JVM test; the picker itself is MSGR-5.2-ANDROID's.
 */
fun defaultTimerLabel(seconds: Long): String {
    if (seconds <= 0L) return "Off"
    val (count, unit) =
        when {
            seconds % WEEK_S == 0L -> seconds / WEEK_S to "week"
            seconds % DAY_S == 0L -> seconds / DAY_S to "day"
            seconds % HOUR_S == 0L -> seconds / HOUR_S to "hour"
            seconds % MINUTE_S == 0L -> seconds / MINUTE_S to "minute"
            else -> seconds to "second"
        }
    return if (count == 1L) "1 $unit" else "$count ${unit}s"
}
