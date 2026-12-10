package app.msgr.core.messaging

import app.msgr.core.content.Content

/**
 * The disappearing-message countdown rules (MSGR-5.2-ANDROID), in one place so the outbox, the receiver and both
 * message stores cannot disagree:
 *
 * - a timer of 0 (or less) means never: no expire_at, ever;
 * - an OUTGOING row's countdown starts when it is sent: expire_at = sent_at + timer ([outgoing]);
 * - an INCOMING row keeps expire_at null until it is first displayed, then expire_at = read_at + timer ([incoming],
 *   [onRead]) — the per-row timer the message arrived with, so a later change of the chat's timer never rewrites it;
 * - a read receipt from the other side never touches local expiry (nothing here is called for one);
 * - a timer under one day marks the row backup_excluded for MSGR-9.2-ANDROID's backups ([backupExcluded]).
 */
object ExpiryRules {
    /** One day in seconds: a timer below it is never backed up. */
    const val BACKUP_MIN_TIMER_SECONDS = 86_400

    /** The longest timer the picker offers (4 weeks), the custom-time bound. */
    const val MAX_TIMER_SECONDS = 2_419_200

    private const val MILLIS_PER_SECOND = 1_000L

    /** The timer a row carries: a missing or negative one is 0 (never). */
    fun timerOf(seconds: Int?): Int = seconds?.coerceAtLeast(0) ?: 0

    /** True when a message under [timerSeconds] must stay out of backups: 0 < timer < one day. */
    fun backupExcluded(timerSeconds: Int): Boolean = timerSeconds in 1 until BACKUP_MIN_TIMER_SECONDS

    /** When a countdown of [timerSeconds] that starts at [startAt] ends; null for no timer. */
    fun expireAt(
        startAt: Long,
        timerSeconds: Int,
    ): Long? {
        if (timerSeconds <= 0) return null
        val duration = timerSeconds * MILLIS_PER_SECOND
        return startAt.coerceAtMost(Long.MAX_VALUE - duration) + duration
    }

    fun videoExpired(document: Content.Attachment, now: Long): Boolean {
        val lifetime = document.attachments.mapNotNull { it.expireAfterSendSeconds }.minOrNull() ?: return false
        val timer = effectiveTimer(timerOf(document.expireTimerSeconds), lifetime)
        return expireAt(document.timestamp, timer)?.let { it <= now } == true
    }

    private fun sendTimer(row: MessageRow): Int? = row.attachments
        .mapNotNull { it.pointer.expireAfterSendSeconds }
        .minOrNull()

    private fun effectiveTimer(chatTimer: Int, attachmentTimer: Int?): Int {
        val cap = attachmentTimer ?: return chatTimer
        return if (chatTimer > 0) minOf(chatTimer, cap) else cap
    }

    /** [row] as this device sends it under [timerSeconds]: the countdown starts at its sent_at. */
    fun outgoing(
        row: MessageRow,
        timerSeconds: Int?,
    ): MessageRow {
        val sendTimer = sendTimer(row)
        val timer = effectiveTimer(timerOf(timerSeconds), sendTimer)
        return row.copy(
            expireTimerSeconds = timer,
            expireAt = expireAt(row.sentAt, timer),
            backupExcluded = sendTimer != null || backupExcluded(timer),
        )
    }

    /** [row] as it arrives under [timerSeconds]: the timer is kept, the countdown waits for [onRead]. */
    fun incoming(
        row: MessageRow,
        timerSeconds: Int?,
    ): MessageRow {
        val sendTimer = sendTimer(row)
        val timer = effectiveTimer(timerOf(timerSeconds), sendTimer)
        return row.copy(
            expireTimerSeconds = timer,
            expireAt = sendTimer?.let { expireAt(minOf(row.sentAt, row.receivedAt ?: row.sentAt), timer) },
            backupExcluded = sendTimer != null || backupExcluded(timer),
        )
    }

    /**
     * [row] first displayed at [now]: read_at is [now] and, when it carries a timer and has no countdown yet, the
     * countdown starts there. A row already counting down keeps its expire_at.
     */
    fun onRead(
        row: MessageRow,
        now: Long,
    ): MessageRow = row.copy(
        readAt = row.readAt ?: now,
        expireAt = row.expireAt ?: expireAt(now, row.expireTimerSeconds),
    )
}
