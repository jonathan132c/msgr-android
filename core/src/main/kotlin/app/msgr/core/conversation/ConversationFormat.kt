package app.msgr.core.conversation

import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The conversation screen's text rules (MSGR-3.6-ANDROID, Conversation artboard): bubble times, the outgoing meta
 * line, the disappearing-message timer label, what a timer-change row says ([TimerChange]), and the first name used in
 * "<Name> is typing". Takes an injected [zone] and [locale] so a JVM test pins "14:02" rather than whatever zone the
 * device is in. The sentences around these pieces — the timer-change sentences included (MSGR-11.26-ANDROID) — are
 * string resources in :app.
 */
class ConversationFormat(
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val locale: Locale = Locale.UK,
) {
    private val time = DateTimeFormatter.ofPattern("HH:mm", locale)

    /** "HH:mm" for a message sent at [epochMillis]. */
    fun time(epochMillis: Long): String = time.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    /**
     * The day-and-time labels (MSGR-34.1-ANDROID) in this format's own zone and locale, so a label's time always
     * matches the bubble times beside it; [clock] decides what "Today" is.
     */
    fun dayTimeLabels(clock: () -> Long): DayTimeLabelFormatter = DayTimeLabelFormatter(clock, zone, locale)

    /**
     * The local calendar day of [epochMillis] in this format's own zone (its epoch day), the zone the labels count
     * "Today" in. MSGR-11.262-ANDROID: a label's "Today" and "Yesterday" change when this does, so :app re-reads it
     * to find the moment an idle, open conversation's labels have gone stale.
     */
    fun labelDay(epochMillis: Long): Long = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate().toEpochDay()

    /**
     * How long from [epochMillis] until the next local midnight in this zone, at least 1 ms (exactly at midnight it is
     * a whole day, never 0). Counted on the calendar, not as 24 h, so a daylight-saving day of 23 or 25 hours ends at
     * its own midnight.
     */
    fun millisUntilNextDay(epochMillis: Long): Long {
        val now = Instant.ofEpochMilli(epochMillis).atZone(zone)
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(zone)
        return (midnight.toInstant().toEpochMilli() - epochMillis).coerceAtLeast(1L)
    }

    /**
     * The line inside an outgoing bubble: "[Edited · ]HH:mm · Sending|Sent|Delivered|Read", or
     * "Not sent · tap to retry" for a failed one.
     */
    fun outgoingMeta(row: MessageRow): String {
        val status = row.status ?: MessageStatus.Sent
        if (status == MessageStatus.Failed) return NOT_SENT
        val edited = if (row.editedAt != null) "$EDITED$SEPARATOR" else ""
        return edited + time(row.sentAt) + SEPARATOR + statusLabel(status)
    }

    /** The time under an incoming bubble: "HH:mm", or "Edited · HH:mm" once the sender edited it (MSGR-5.6-ANDROID). */
    fun incomingMeta(row: MessageRow): String {
        val edited = if (row.editedAt != null) "$EDITED$SEPARATOR" else ""
        return edited + time(row.sentAt)
    }

    /** Sending, Sent, Delivered, Read (Failed has its own line, [NOT_SENT]). */
    fun statusLabel(status: MessageStatus): String = when (status) {
        MessageStatus.Sending -> "Sending"
        MessageStatus.Sent -> "Sent"
        MessageStatus.Delivered -> "Delivered"
        MessageStatus.Read -> "Read"
        MessageStatus.Failed -> NOT_SENT
    }

    /** Fixed copy and the timer-label rule. */
    companion object {
        /** The meta separator, as drawn: a middle dot between spaces. */
        const val SEPARATOR = " · "

        /** Prefix of an edited message's meta line. */
        const val EDITED = "Edited"

        /** The meta line of a message that failed every attempt; tapping the bubble retries it. */
        const val NOT_SENT = "Not sent · tap to retry"

        /**
         * A disappearing-message timer as words inside a sentence: [formatTimer]'s label (604 800 → "1 week",
         * 172 800 → "2 days", 30 → "30 seconds"), but "off" for 0 or less, which reads in running text.
         */
        fun timerLabel(seconds: Int): String = if (seconds <= 0) "off" else formatTimer(seconds)

        /**
         * What a timer-change row (MSGR-5.2-ANDROID, the Conversation artboard's centred system row) says, for a timer
         * of [seconds] changed by [byName] — the changer's first name, or null when it was this device. Only the facts
         * (MSGR-11.26-ANDROID): :app words them through its conversation_timer_* string resources, so the sentence
         * can be translated.
         */
        fun timerChange(
            seconds: Int,
            byName: String?,
        ): TimerChange = TimerChange(byName, if (seconds <= 0) null else formatTimer(seconds))

        /** The first word of a display name ("Mara Okafor" → "Mara"); the whole name when it has one word. */
        fun firstName(name: String): String = name.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
    }
}

/**
 * The facts of one timer-change row (MSGR-11.26-ANDROID): who changed the timer ([byName], null = this device) and
 * what to ([timer], [formatTimer]'s words such as "1 week"; null = turned off). :app's MessageBubble picks the
 * conversation_timer_{set,off}_by_{you,peer} string resource from them.
 */
data class TimerChange(
    val byName: String?,
    val timer: String?,
)
