package app.msgr.core.calls

import app.msgr.core.content.CallEndReason
import app.msgr.core.content.CallMessageType
import app.msgr.core.content.Content
import app.msgr.core.content.IceCandidate
import app.msgr.core.log.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the machine's outgoing signaling goes: [CallSignaling] in :app, a recording list in tests. */
fun interface CallSignalSink {
    /** Sends [call] to [peerAci] (encrypted, envelope type `call`). Must not block on the network. */
    fun send(
        peerAci: String,
        call: Content.Call,
    )
}

/** What an incoming signaling message meant, for :app's media engine. Carries the SDP or candidates it needs once. */
sealed interface CallEvent {
    /** A new call is ringing here; [offerSdp] is applied when the user answers. */
    class Ringing(
        val offerSdp: String,
    ) : CallEvent {
        override fun toString(): String = "Ringing"
    }

    /** The callee answered: apply [answerSdp] as the remote description. */
    class Answered(
        val answerSdp: String,
    ) : CallEvent {
        override fun toString(): String = "Answered"
    }

    /** Remote ICE candidates for the current call. */
    class RemoteCandidates(
        val candidates: List<IceCandidate>,
    ) : CallEvent {
        override fun toString(): String = "RemoteCandidates(count=${candidates.size})"
    }

    /** The current call ended because of [reason]. */
    data class Ended(
        val reason: TransitionReason,
    ) : CallEvent

    /** An offer arrived during a call: busy was sent and nothing changed here. */
    data object BusySent : CallEvent

    /** Not for the current call (another callId, a stale or duplicate message): nothing changed. */
    data object Ignored : CallEvent
}

/**
 * The 1:1 call state machine (MSGR-8.2-ANDROID): idle → outgoingRinging → connected → ended, and idle →
 * incomingRinging → connected → ended, every transition recorded with a [TransitionReason] in [transitions].
 *
 * - An outgoing call unanswered for [RING_TIMEOUT_MS] ends on the next [tick] with exactly one hangup (reason
 *   timeout); an incoming one that rings that long ends quietly as missed (the caller's own timeout hangs up).
 * - Any offer while a call is ringing or connected is answered with busy and changes nothing.
 * - Signaling for another callId is ignored.
 *
 * Time is the injected [clock] only, advanced by explicit [tick] calls (:app ticks it every second; tests pin it), so
 * nothing here sleeps or starts a timer. Thread-safe: every method is synchronized, and [signals] must not block.
 * Logs event names only — never an SDP, a candidate or an audio level.
 */
// detekt TooManyFunctions: one method per user action and per incoming message type is the machine's surface.
// ReturnCount: the handlers are guard clauses — each early return is "this message does not apply".
@Suppress("TooManyFunctions", "ReturnCount")
class CallStateMachine(
    private val clock: () -> Long,
    private val signals: CallSignalSink,
    private val logger: Logger? = null,
) {
    private val current = MutableStateFlow(CallSnapshot())
    private val history = mutableListOf<CallTransition>()

    /** The current call, for the screen and the service. */
    val snapshot: StateFlow<CallSnapshot> = current.asStateFlow()

    /** Every transition since this machine was built, oldest first. */
    val transitions: List<CallTransition>
        @Synchronized get() = history.toList()

    /** Places a call to [peerAci] with [offerSdp]; false (nothing sent) while another call is in progress. */
    @Synchronized
    fun startOutgoing(
        peerAci: String,
        callId: String,
        offerSdp: String,
        video: Boolean,
    ): Boolean {
        if (current.value.inProgress) return false
        val now = clock()
        move(
            CallSnapshot(CallState.OutgoingRinging, peerAci, callId, video, outgoing = true, startedAt = now),
            TransitionReason.LocalOffer,
            now,
        )
        signals.send(peerAci, Content.Call(callId, CallMessageType.Offer, sdp = offerSdp, video = video))
        return true
    }

    /** Answers the ringing call with [answerSdp]; false when nothing is ringing here. */
    @Synchronized
    fun answer(answerSdp: String): Boolean {
        val call = current.value
        if (call.state != CallState.IncomingRinging) return false
        val now = clock()
        move(call.copy(state = CallState.Connected, connectedAt = now), TransitionReason.LocalAnswer, now)
        signals.send(
            checkNotNull(call.peerAci),
            Content.Call(checkNotNull(call.callId), CallMessageType.Answer, sdp = answerSdp, video = call.video),
        )
        return true
    }

    /** Declines the ringing call (hangup, reason declined); false when nothing is ringing here. */
    @Synchronized
    fun decline(): Boolean = current.value.state == CallState.IncomingRinging && endLocally(TransitionReason.Declined)

    /** Leaves (or cancels) the current call: one hangup, reason normal. False when there is none. */
    @Synchronized
    fun hangup(): Boolean = current.value.inProgress && endLocally(TransitionReason.LocalHangup)

    /** The media connection failed: one hangup, reason failed. False when there is no call. */
    @Synchronized
    fun fail(): Boolean = current.value.inProgress && endLocally(TransitionReason.Failed)

    /**
     * Applies the ring timeout at the clock's current time: an outgoing call ringing for [RING_TIMEOUT_MS] ends with
     * one hangup (reason timeout), an incoming one ends as missed with none. True when it ended a call.
     */
    @Synchronized
    fun tick(): Boolean {
        val call = current.value
        val ringing = call.state == CallState.OutgoingRinging || call.state == CallState.IncomingRinging
        val started = call.startedAt ?: return false
        if (!ringing || clock() - started < RING_TIMEOUT_MS) return false
        if (call.state == CallState.OutgoingRinging) return endLocally(TransitionReason.Timeout)
        endRemotely(call, TransitionReason.Timeout)
        return true
    }

    /** Sends a batch of this device's ICE [candidates] for the current call; false (nothing sent) without one. */
    @Synchronized
    fun sendCandidates(candidates: List<IceCandidate>): Boolean {
        val call = current.value
        if (!call.inProgress || candidates.isEmpty()) return false
        signals.send(
            checkNotNull(call.peerAci),
            Content.Call(checkNotNull(call.callId), CallMessageType.Ice, candidates = candidates, video = call.video),
        )
        return true
    }

    /** Applies one decrypted signaling message from [peerAci]; see [CallEvent] for what the caller does next. */
    @Synchronized
    fun onSignal(
        peerAci: String,
        call: Content.Call,
    ): CallEvent {
        if (call.type == CallMessageType.Offer) return onOffer(peerAci, call)
        val active = current.value
        if (!active.inProgress || active.callId != call.callId || active.peerAci != peerAci) {
            logger?.info(TAG, "call_signal_ignored")
            return CallEvent.Ignored
        }
        return when (call.type) {
            CallMessageType.Answer -> onAnswer(active, call)
            CallMessageType.Ice -> CallEvent.RemoteCandidates(call.candidates.orEmpty())
            CallMessageType.Hangup -> {
                val timedOut = call.reason == CallEndReason.Timeout
                endRemotely(active, if (timedOut) TransitionReason.Timeout else TransitionReason.RemoteHangup)
            }
            CallMessageType.Busy ->
                if (active.state == CallState.OutgoingRinging) {
                    endRemotely(active, TransitionReason.RemoteBusy)
                } else {
                    CallEvent.Ignored
                }
            CallMessageType.Offer -> CallEvent.Ignored
        }
    }

    private fun onOffer(
        peerAci: String,
        offer: Content.Call,
    ): CallEvent {
        val active = current.value
        if (active.inProgress) {
            // A repeat of the offer that is already ringing here is not a second call.
            if (active.callId == offer.callId && active.peerAci == peerAci) return CallEvent.Ignored
            logger?.info(TAG, "call_busy_sent")
            signals.send(peerAci, Content.Call(offer.callId, CallMessageType.Busy, video = offer.video))
            return CallEvent.BusySent
        }
        val now = clock()
        val ringing =
            CallSnapshot(
                state = CallState.IncomingRinging,
                peerAci = peerAci,
                callId = offer.callId,
                video = offer.video,
                outgoing = false,
                startedAt = now,
            )
        move(ringing, TransitionReason.RemoteOffer, now)
        return CallEvent.Ringing(checkNotNull(offer.sdp))
    }

    private fun onAnswer(
        active: CallSnapshot,
        answer: Content.Call,
    ): CallEvent {
        if (active.state != CallState.OutgoingRinging) return CallEvent.Ignored
        val now = clock()
        move(active.copy(state = CallState.Connected, connectedAt = now), TransitionReason.RemoteAnswer, now)
        return CallEvent.Answered(checkNotNull(answer.sdp))
    }

    private fun endRemotely(
        active: CallSnapshot,
        reason: TransitionReason,
    ): CallEvent {
        val now = clock()
        move(active.copy(state = CallState.Ended, endedAt = now, endReason = reason), reason, now)
        return CallEvent.Ended(reason)
    }

    /** Ends the current call for a local [reason] and sends its one hangup. Always true. */
    private fun endLocally(reason: TransitionReason): Boolean {
        val call = current.value
        val now = clock()
        move(call.copy(state = CallState.Ended, endedAt = now, endReason = reason), reason, now)
        val hangup =
            Content.Call(
                checkNotNull(call.callId),
                CallMessageType.Hangup,
                video = call.video,
                reason = reason.hangupReason(),
            )
        signals.send(checkNotNull(call.peerAci), hangup)
        return true
    }

    private fun move(
        next: CallSnapshot,
        reason: TransitionReason,
        now: Long,
    ) {
        history += CallTransition(current.value.state, next.state, reason, now)
        current.value = next
        logger?.info(TAG, "call_transition")
    }

    /** The ring timeout. */
    companion object {
        /** An unanswered call rings for 60 s. */
        const val RING_TIMEOUT_MS = 60_000L
        private const val TAG = "msgr.call"
    }
}
