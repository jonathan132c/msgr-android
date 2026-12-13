package app.msgr.core.conversation

import app.msgr.core.messaging.MessageRow

/**
 * The space above one message row and whether a day-and-time label sits there (MSGR-34.1-ANDROID).
 *
 * [dp] is the gap's size in density-independent pixels; null is "the list's existing default spacing", which this
 * rule never restates so the default cannot drift from the list's own value.
 */
enum class TimeGap(
    val dp: Int?,
    val labelled: Boolean,
) {
    /** Less than 20 minutes after the previous message: the list's default spacing, no label. */
    Default(null, false),

    /** 20 minutes up to and including 2 hours after the previous message: a 12 dp gap, no label. */
    Wide(WIDE_GAP_DP, false),

    /** More than 2 hours after the previous message, or the first message of the conversation: 20 dp and a label. */
    Labelled(LABELLED_GAP_DP, true),
}

private const val WIDE_GAP_DP = 12
private const val LABELLED_GAP_DP = 20

/**
 * The ONE spacing rule between two consecutive messages (MSGR-34.1-ANDROID): the elapsed time between their
 * [MessageRow.sentAt] stamps, in raw milliseconds, picks a [TimeGap]. A message's kind and direction never enter it.
 * A negative difference (a skewed sender clock) is under 20 minutes, so it keeps the default spacing.
 */
object TimeGaps {
    private const val MINUTE_MS = 60_000L
    private const val WIDE_AFTER_MS = 20 * MINUTE_MS
    private const val LABELLED_AFTER_MS = 120 * MINUTE_MS

    /** The gap above a message sent at [sentAt], the one before it sent at [previousSentAt] (null = the first one). */
    fun between(
        previousSentAt: Long?,
        sentAt: Long,
    ): TimeGap {
        if (previousSentAt == null) return TimeGap.Labelled
        val elapsed = sentAt - previousSentAt
        return when {
            elapsed < WIDE_AFTER_MS -> TimeGap.Default
            elapsed <= LABELLED_AFTER_MS -> TimeGap.Wide
            else -> TimeGap.Labelled
        }
    }

    /** [between] for two rows: only their send times count, so no kind or direction can change the outcome. */
    fun between(
        previous: MessageRow?,
        message: MessageRow,
    ): TimeGap = between(previous?.sentAt, message.sentAt)
}
