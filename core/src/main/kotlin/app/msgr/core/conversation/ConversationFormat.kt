package app.msgr.core.conversation

import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The conversation screen's text rules (MSGR-3.6-ANDROID, Conversation artboard): bubble times, the outgoing meta
 * line, the disappearing-message timer label and the first name used in "<Name> is typing". Takes an injected
 * [zone] and [locale] so a JVM test pins "14:02" rather than whatever zone the device is in. The sentences around
 * these pieces are string resources in :app.
 */
class ConversationFormat(
    private val zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.UK,
) {
    private val time = DateTimeFormatter.ofPattern("HH:mm", locale)

    /** "HH:mm" for a message sent at [epochMillis]. */
    fun time(epochMillis: Long): String = time.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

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

        private const val MINUTE = 60
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR
        private const val WEEK = 7 * DAY

        /**
         * A disappearing-message timer as words: the largest unit that divides [seconds] exactly
         * (604 800 → "1 week", 172 800 → "2 days", 28 800 → "8 hours", 300 → "5 minutes", 30 → "30 seconds");
         * "off" for 0 or less.
         */
        fun timerLabel(seconds: Int): String {
            if (seconds <= 0) return "off"
            val (count, unit) =
                when {
                    seconds % WEEK == 0 -> seconds / WEEK to "week"
                    seconds % DAY == 0 -> seconds / DAY to "day"
                    seconds % HOUR == 0 -> seconds / HOUR to "hour"
                    seconds % MINUTE == 0 -> seconds / MINUTE to "minute"
                    else -> seconds to "second"
                }
            return if (count == 1) "1 $unit" else "$count ${unit}s"
        }

        /** The first word of a display name ("Mara Okafor" → "Mara"); the whole name when it has one word. */
        fun firstName(name: String): String = name.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
    }
}
