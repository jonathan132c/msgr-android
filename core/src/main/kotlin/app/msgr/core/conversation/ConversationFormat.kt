package app.msgr.core.conversation

import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The conversation screen's text rules (MSGR-3.6-ANDROID, Conversation artboard): bubble times, the outgoing meta
 * line, the disappearing-message timer label and timer-change rows, and the first name used in "<Name> is typing".
 * Takes an injected [zone] and [locale] so a JVM test pins "14:02" rather than whatever zone the device is in. The
 * other sentences around these pieces are string resources in :app.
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

        /**
         * A disappearing-message timer as words inside a sentence: [formatTimer]'s label (604 800 → "1 week",
         * 172 800 → "2 days", 30 → "30 seconds"), but "off" for 0 or less, which reads in running text.
         */
        fun timerLabel(seconds: Int): String = if (seconds <= 0) "off" else formatTimer(seconds)

        /**
         * A timer-change row (MSGR-5.2-ANDROID, the Conversation artboard's centred system row): "You set
         * disappearing messages to 1 week" / "Mara set disappearing messages to 1 week" for a timer of [seconds],
         * or "You turned off disappearing messages" / "Mara turned off disappearing messages" for 0. [byName] is the
         * changer's first name, or null when it was this device.
         */
        fun timerChange(
            seconds: Int,
            byName: String?,
        ): String {
            val who = byName ?: "You"
            return if (seconds <= 0) {
                "$who turned off disappearing messages"
            } else {
                "$who set disappearing messages to ${formatTimer(seconds)}"
            }
        }

        /** The first word of a display name ("Mara Okafor" → "Mara"); the whole name when it has one word. */
        fun firstName(name: String): String = name.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
    }
}
