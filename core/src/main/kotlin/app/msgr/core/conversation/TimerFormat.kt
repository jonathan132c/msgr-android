package app.msgr.core.conversation

import app.msgr.core.messaging.ExpiryRules

private const val MINUTE_S = 60L
private const val HOUR_S = 60L * MINUTE_S
private const val DAY_S = 24L * HOUR_S
private const val WEEK_S = 7L * DAY_S

/**
 * A disappearing-message timer as the Timer screen labels it (MSGR-5.2-ANDROID): "Off" for 0 (or less), otherwise the
 * largest whole unit that divides [seconds] exactly — "30 seconds", "5 minutes", "1 hour", "8 hours", "1 day",
 * "1 week", "4 weeks", and custom values the same way ("3 days", "90 seconds"). The ONE label rule: the header
 * subtitle, the timer-change rows and the Privacy row are all built on it.
 */
fun formatTimer(seconds: Long): String {
    if (seconds <= 0L) return TimerOptions.OFF_LABEL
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

/** [formatTimer] for an Int timer, the type conversations and messages store it as. */
fun formatTimer(seconds: Int): String = formatTimer(seconds.toLong())

/** A unit of the custom-time picker, and how many seconds one of it is. */
enum class TimerUnit(
    val seconds: Long,
) {
    Seconds(1L),
    Minutes(MINUTE_S),
    Hours(HOUR_S),
    Days(DAY_S),
    Weeks(WEEK_S),
}

/**
 * The Timer screen's choices (MSGR-5.2-ANDROID, Timer artboard): exactly Off, 30 seconds, 5 minutes, 1 hour, 8 hours,
 * 1 day, 1 week and 4 weeks, then "Custom time" — a number and a unit bounded to 1 second .. 4 weeks. Pure so the
 * screen's list and the custom bound are pinned by a JVM test.
 */
object TimerOptions {
    /** The label of timer 0. */
    const val OFF_LABEL = "Off"

    /** The last row, which opens the number + unit picker. */
    const val CUSTOM_LABEL = "Custom time"

    /** The preset timers in screen order, in seconds (0 = off). */
    val PRESETS: List<Int> = listOf(0, 30, 300, 3_600, 28_800, 86_400, 604_800, ExpiryRules.MAX_TIMER_SECONDS)

    /** True when [seconds] is one of the [PRESETS]; any other positive timer shows as "Custom time". */
    fun isPreset(seconds: Int): Boolean = seconds in PRESETS

    /**
     * [amount] of [unit] as a timer in seconds, or null when it falls outside 1 second .. 4 weeks (the custom bound).
     */
    fun custom(
        amount: Long,
        unit: TimerUnit,
    ): Int? {
        if (amount <= 0L || amount > ExpiryRules.MAX_TIMER_SECONDS / unit.seconds) return null
        return (amount * unit.seconds).toInt()
    }
}
