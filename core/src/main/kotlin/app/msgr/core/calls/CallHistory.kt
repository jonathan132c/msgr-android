package app.msgr.core.calls

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageRow

/**
 * One stored call and its conversation (MSGR-8.7-ANDROID), as MessageStore.callHistory reads them: the Calls tab
 * shows the same call rows the conversation does, so the two can never disagree.
 */
data class CallHistoryEntry(
    val message: MessageRow,
    val conversation: ConversationRow,
) {
    /** Ids only: the row and the conversation carry titles and bodies. */
    override fun toString(): String = "CallHistoryEntry(message=${message.id}, conversation=${conversation.id})"
}

/**
 * One Calls-tab row as the screen draws it (MSGR-8.7-ANDROID): who ([title], the conversation's resolved title — the
 * contact rule of ContactTitle, never a raw aci when a name is known), which way, voice or video, how it ended, when
 * ([at], the call's start) and, only for a call that connected, how long ([durationMs]). [canCall] is the call policy
 * ([CallPolicy]) for the callback buttons.
 */
data class CallHistoryItem(
    val id: String,
    val conversationId: String,
    val peerAci: String?,
    val title: String,
    val outgoing: Boolean,
    val video: Boolean,
    val outcome: CallOutcome,
    val at: Long,
    val durationMs: Long?,
    val canCall: Boolean,
) {
    /** Ids and flags only: the title is a contact's name. */
    override fun toString(): String = "CallHistoryItem(id=$id, outcome=$outcome, video=$video, outgoing=$outgoing)"
}

/** The Calls tab's display rules (MSGR-8.7-ANDROID): pure, so they unit-test on the JVM without an emulator. */
object CallHistory {
    /** [entries] as rows, in the order given (the store's newest-first order). */
    fun items(entries: List<CallHistoryEntry>): List<CallHistoryItem> = entries.map(::item)

    /**
     * [entry] as a row. The direction comes from the row's sender (the peer sent an incoming call's row); an
     * unreadable body reads as an ended voice call of 0:00, as in the conversation.
     */
    fun item(entry: CallHistoryEntry): CallHistoryItem {
        val record = CallRecord.fromBody(entry.message.body) ?: CallRecord(CallOutcome.Ended, video = false)
        val conversation = entry.conversation
        return CallHistoryItem(
            id = entry.message.id,
            conversationId = conversation.id,
            peerAci = conversation.peerAci,
            title = ChatListFormat.displayTitle(conversation).ifBlank { conversation.peerAci.orEmpty() },
            outgoing = entry.message.senderAci != conversation.peerAci,
            video = record.video,
            outcome = record.outcome,
            at = entry.message.sentAt,
            durationMs = record.durationMs.takeIf { record.outcome == CallOutcome.Ended },
            canCall = CallPolicy.canCall(conversation),
        )
    }

    /**
     * The row's second line: "Incoming voice call" / "Outgoing video call" for a call that connected, else the
     * conversation's own wording — "Missed voice call", "Declined video call", "Unanswered voice call".
     */
    fun label(item: CallHistoryItem): String {
        val medium = if (item.video) "video" else "voice"
        return when (item.outcome) {
            CallOutcome.Ended -> (if (item.outgoing) "Outgoing" else "Incoming") + " $medium call"
            else -> CallRecord(item.outcome, item.video).summary()
        }
    }
}

/** Who may be called (MSGR-8.7-ANDROID): the ONE rule for the conversation header and the Calls tab's buttons. */
object CallPolicy {
    /**
     * A loaded 1:1 conversation that is neither a message request nor blocked (MSGR-8.2-ANDROID), and whose peer's
     * changed safety number is not waiting to be accepted ([safetyNumberChanged]).
     */
    fun canCall(
        conversation: ConversationRow?,
        safetyNumberChanged: Boolean = false,
    ): Boolean = conversation?.peerAci != null && !conversation.request && !conversation.blocked && !safetyNumberChanged
}
