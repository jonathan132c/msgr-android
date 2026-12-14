package app.msgr.android.notify

import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult

/**
 * Which processed envelopes may post a notification (MSGR-3.7-ANDROID), kept free of Android types so the rule is a
 * plain JVM test (NotificationGateTest).
 */
internal object NotificationGate {
    /**
     * The message id worth looking up, or null: only a freshly stored envelope ([ReceiveResult.Stored]; a replay acks
     * with a null result) and only while the app is NOT in the foreground.
     */
    fun candidate(
        outcome: EnvelopeOutcome,
        foreground: Boolean,
    ): String? {
        if (foreground) return null
        val result = (outcome as? EnvelopeOutcome.Ack)?.result
        return (result as? ReceiveResult.Stored)?.messageId
    }

    /** True for an incoming text: a sentSync (this account's own message from another device) is Stored too. */
    fun notifies(
        row: MessageRow,
        selfAci: String,
    ): Boolean = row.kind == MessageKind.Text && row.senderAci != selfAci && row.body != null

    /**
     * MSGR-19.4-ANDROID: the reaction worth looking up, or null — only a [ReceiveResult.ReactionStored] (a peer's new
     * or changed emoji on a message this account authored) and only while the app is NOT in the foreground. Apart
     * from [candidate], which stays the message rule it always was.
     */
    fun reactionCandidate(
        outcome: EnvelopeOutcome,
        foreground: Boolean,
    ): ReceiveResult.ReactionStored? {
        if (foreground) return null
        return (outcome as? EnvelopeOutcome.Ack)?.result as? ReceiveResult.ReactionStored
    }

    /**
     * MSGR-19.4-ANDROID: true when [reactorAci]'s reaction to [target] may notify — the user authored [target] and
     * did not react to it themself. Re-derived here over the stored row, not trusted from the receiver's signal.
     */
    fun reactionNotifies(
        target: MessageRow,
        reactorAci: String,
        selfAci: String,
    ): Boolean = target.senderAci == selfAci && reactorAci != selfAci
}
