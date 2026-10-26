package app.msgr.core.calls

import app.msgr.core.content.CallEndReason

/** Where the one 1:1 call of this device stands (MSGR-8.2-ANDROID). */
enum class CallState {
    /** No call. */
    Idle,

    /** This device sent an offer and is waiting for an answer (at most 60 s). */
    OutgoingRinging,

    /** A peer's offer is ringing here, waiting for Answer or Decline. */
    IncomingRinging,

    /** Both sides agreed; media flows. */
    Connected,

    /** The call is over; [CallSnapshot.endReason] says why. A new offer or call starts afresh from here. */
    Ended,
}

/** Why a [CallTransition] happened: every state change records one (MSGR-8.2-ANDROID). */
enum class TransitionReason {
    /** This device placed the call. */
    LocalOffer,

    /** A peer's offer arrived while no call was in progress. */
    RemoteOffer,

    /** The user answered the ringing call. */
    LocalAnswer,

    /** The callee answered this device's offer. */
    RemoteAnswer,

    /** The user left (Leave) or cancelled the call. */
    LocalHangup,

    /** The peer hung up (any hangup reason but a timeout). */
    RemoteHangup,

    /** The user declined the ringing call. */
    Declined,

    /** The callee was already in a call. */
    RemoteBusy,

    /** Nobody answered within [CallStateMachine.RING_TIMEOUT_MS]. */
    Timeout,

    /** The media connection failed. */
    Failed,
}

/** One recorded state change: [from] → [to] at [at] (epoch ms) because of [reason]. */
data class CallTransition(
    val from: CallState,
    val to: CallState,
    val reason: TransitionReason,
    val at: Long,
)

/**
 * Everything the call screen and the service need to know about the current call (MSGR-8.2-ANDROID). Holds no SDP and
 * no candidate: the machine passes those straight through, it never keeps them.
 */
data class CallSnapshot(
    val state: CallState = CallState.Idle,
    val peerAci: String? = null,
    val callId: String? = null,
    val video: Boolean = false,
    /** True when this device placed the call. */
    val outgoing: Boolean = false,
    /** When the call started ringing (epoch ms), or null when there is no call. */
    val startedAt: Long? = null,
    /** When it connected, or null when it never did. */
    val connectedAt: Long? = null,
    /** When it ended, or null while it lasts. */
    val endedAt: Long? = null,
    /** Why it ended, or null while it lasts. */
    val endReason: TransitionReason? = null,
) {
    /**
     * True while a call is ringing or connected: every new offer gets busy, and the shell offers "return to call"
     * (MSGR-8.7-ANDROID). A ring timeout, a hangup on either side, a decline or a failure ends it.
     */
    val inProgress: Boolean
        get() = state == CallState.OutgoingRinging || state == CallState.IncomingRinging || state == CallState.Connected

    /**
     * The system row and Calls-tab record an ended call leaves (MSGR-8.2-ANDROID, MSGR-8.7-ANDROID), keyed by
     * [callId]: a call that connected ended, lasting from connect to end; one that never did is unanswered when this
     * device placed it, declined when the user declined it here, and missed otherwise. Null while the call lasts.
     */
    fun record(): CallRecord? {
        if (state != CallState.Ended) return null
        val connected = connectedAt
        val duration = if (connected != null) (endedAt ?: connected) - connected else 0L
        val outcome =
            when {
                connected != null -> CallOutcome.Ended
                outgoing -> CallOutcome.Unanswered
                endReason == TransitionReason.Declined -> CallOutcome.Declined
                else -> CallOutcome.Missed
            }
        return CallRecord(outcome, video, duration.coerceAtLeast(0L), callId)
    }
}

/** The hangup reason a local [TransitionReason] sends, or null for one that sends no hangup. */
internal fun TransitionReason.hangupReason(): CallEndReason? = when (this) {
    TransitionReason.LocalHangup -> CallEndReason.Normal
    TransitionReason.Declined -> CallEndReason.Declined
    TransitionReason.Timeout -> CallEndReason.Timeout
    TransitionReason.Failed -> CallEndReason.Failed
    else -> null
}
