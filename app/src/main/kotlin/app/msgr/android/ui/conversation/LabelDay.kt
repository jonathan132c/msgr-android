package app.msgr.android.ui.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.conversation.DayTimeLabelFormatter
import kotlinx.coroutines.delay

/** [MessageList]'s day-and-time labels on [clock], re-made whenever [rememberLabelDay]'s day turns. */
@Composable
internal fun rememberDayTimeLabels(
    format: ConversationFormat,
    clock: () -> Long,
): DayTimeLabelFormatter {
    val labelDay = rememberLabelDay(format, clock)
    return remember(format, clock, labelDay) { format.dayTimeLabels(clock) }
}

/**
 * The local calendar day the day-and-time labels are cut for (MSGR-11.262-ANDROID): it changes at the zone's midnight,
 * so [MessageList] re-makes its labels then, and an idle open conversation's "Today · 23:30" reads "Yesterday · 23:30"
 * without a new message, a scroll or any other recomposition.
 *
 * The wait is to the next midnight but never more than [DAY_CHECK_MAX_MS]: a delay runs on uptime, which does not
 * count deep sleep, so a long single wait would fire hours late. Re-reading the day every minute, as the Stories tab
 * re-cuts its ages, bounds the lateness to one minute. Writing an unchanged day does nothing.
 */
@Composable
internal fun rememberLabelDay(
    format: ConversationFormat,
    clock: () -> Long,
): Long {
    var day by remember(format, clock) { mutableLongStateOf(format.labelDay(clock())) }
    LaunchedEffect(format, clock) {
        while (true) {
            delay(format.millisUntilNextDay(clock()).coerceAtMost(DAY_CHECK_MAX_MS))
            day = format.labelDay(clock())
        }
    }
    return day
}

/** The longest [rememberLabelDay] waits before it reads the day again, whatever the time to midnight. */
private const val DAY_CHECK_MAX_MS = 60_000L
