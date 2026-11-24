package app.msgr.android.ui.conversation

import app.msgr.core.messaging.MessageRow

/**
 * Decides when the conversation list has a new newest message (MSGR-3.10-ANDROID): only when a message that was not in
 * the previous emission becomes the newest one. Pure so it unit-tests on the JVM.
 *
 * - The first non-empty emission is a baseline, never an arrival: the route starts from an empty list and then emits
 *   the loaded rows each time the list re-enters composition (back from the timer screen, a rotation), and scrolling
 *   then would override the position the list state just restored.
 * - Removing the newest row (a disappearing message expiring) makes an older, already-shown row the newest; that is
 *   not an arrival either.
 *
 * What an arrival then does — scroll, or the "New messages" pill — is [NewMessages]' rule (MSGR-21.4-ANDROID).
 */
internal class NewestArrival {
    private var known: Set<String> = emptySet()
    private var newest: String? = null

    /** The newest ID of the emission before the last one observed: the row an arrival lands below. */
    var previousNewest: String? = null
        private set

    /** Records [ids] (oldest first) and returns the newest ID when it just arrived, else null. */
    fun observe(ids: List<String>): String? {
        val previous = known
        previousNewest = newest
        known = ids.toHashSet()
        newest = ids.lastOrNull()
        val latest = newest ?: return null
        return if (previous.isEmpty() || latest in previous) null else latest
    }
}

/** What an arrival does to the list (MSGR-21.4-ANDROID). */
internal sealed interface ArrivalOutcome {
    /** Scroll to the newest row; the pill, if one shows, goes. */
    data object ScrollToNewest : ArrivalOutcome

    /** Leave the list where it is; the pill reads [count] new messages. */
    data class ShowPill(
        val count: Int,
    ) : ArrivalOutcome
}

/**
 * The "New messages" pill rule (MSGR-21.4-ANDROID, superseding the received half of MSGR-3.10-ANDROID): a message the
 * user SENT scrolls to the bottom as before; a RECEIVED one scrolls only when the list is already at the bottom, and
 * otherwise leaves the reading position alone and counts toward the pill. Pure so it unit-tests on the JVM.
 */
internal object NewMessages {
    /**
     * True when the reversed list sits at its bottom: item 0 (the typing row or the newest message) first, at offset 0.
     * Only meaningful for the layout BEFORE an arrival: once a row is inserted below, LazyColumn re-anchors by key and
     * the new row can become a partly visible item 0 at a non-zero offset, so the caller reads it during composition.
     */
    fun isAtBottom(
        firstIndex: Int,
        firstOffset: Int,
    ): Boolean = firstIndex == 0 && firstOffset == 0

    /** The rows after [previousNewest] (oldest first); just the newest one when that row is no longer in [rows]. */
    fun arrivedRows(
        rows: List<MessageRow>,
        previousNewest: String?,
    ): List<MessageRow> {
        val after = rows.indexOfLast { it.id == previousNewest }
        return if (after >= 0) rows.drop(after + 1) else rows.takeLast(1)
    }

    /** What the [arrived] rows (oldest first) do, given whether the list [atBottom] and the pill's [unread] count. */
    fun outcome(
        arrived: List<MessageRow>,
        selfAci: String,
        atBottom: Boolean,
        unread: Int,
    ): ArrivalOutcome {
        val sentHere = arrived.lastOrNull()?.senderAci == selfAci
        if (sentHere || atBottom) return ArrivalOutcome.ScrollToNewest
        return ArrivalOutcome.ShowPill(unread + arrived.count { it.senderAci != selfAci })
    }

    /**
     * Which of the [arrived] rows (oldest first) play an entrance (MSGR-21.1-ANDROID), and whether the typing row
     * fades out first. Only an arrival — never an open, an older page, a status change or an expiry, which
     * [NewestArrival] does not report — and only one that scrolls: at the bottom every arrived row moves; scrolled
     * away only the rows the user sent (which scroll the list down, MSGR-3.10-ANDROID), while received ones are added
     * still and counted by the pill. Rows start [MessageMotion.staggerDelay] apart in order; when [typingShown] and a
     * peer's row moves, the typing row fades out first and the peer's rows start [MessageMotion.typingOutMs] later.
     */
    fun entrances(
        arrived: List<MessageRow>,
        selfAci: String,
        atBottom: Boolean,
        typingShown: Boolean,
    ): EntrancePlan {
        if (outcome(arrived, selfAci, atBottom, unread = 0) is ArrivalOutcome.ShowPill) return EntrancePlan.NONE
        val moving = if (atBottom) arrived else arrived.filter { it.senderAci == selfAci }
        val typingOut = typingShown && moving.any { it.senderAci != selfAci }
        val entrances =
            moving.mapIndexed { index, row ->
                val sent = row.senderAci == selfAci
                val afterTyping = if (typingOut && !sent) MessageMotion.typingOutMs else 0L
                Entrance(
                    id = row.id,
                    kind = if (sent) EntranceKind.Send else EntranceKind.Receive,
                    delayMs = MessageMotion.staggerDelay(index) + afterTyping,
                )
            }
        return EntrancePlan(entrances, typingOut)
    }
}

/** Which entrance a row plays: lifting out of the composer, or rising in from below. */
internal enum class EntranceKind { Send, Receive }

/** One row's one-shot entrance: [kind], starting [delayMs] after the arrival. */
internal data class Entrance(
    val id: String,
    val kind: EntranceKind,
    val delayMs: Long,
)

/** What one arrival animates: the rows' [entrances], and whether the typing row fades out first ([typingOut]). */
internal data class EntrancePlan(
    val entrances: List<Entrance>,
    val typingOut: Boolean,
) {
    companion object {
        /** Nothing moves. */
        val NONE = EntrancePlan(emptyList(), typingOut = false)
    }
}
