package app.msgr.core.calls

import app.msgr.core.content.IceCandidate

/**
 * Trickles this device's ICE candidates in batches (MSGR-8.2-ANDROID): candidates gathered within [intervalMs] of the
 * first one in a batch go out together in ONE `ice` message, so a burst of a dozen candidates costs one envelope, not
 * twelve. Time is the injected [clock], advanced by explicit [tick] calls (:app ticks every [intervalMs]); nothing
 * here sleeps. Thread-safe: libwebrtc reports candidates on its own thread while the ticker runs on another.
 */
class IceCandidateBatcher(
    private val clock: () -> Long,
    private val flush: (List<IceCandidate>) -> Unit,
    private val intervalMs: Long = INTERVAL_MS,
) {
    private val pending = mutableListOf<IceCandidate>()
    private var firstAt: Long? = null

    /** Queues [candidate]; the batch it starts is flushed by the first [tick] at least [intervalMs] later. */
    @Synchronized
    fun add(candidate: IceCandidate) {
        if (pending.isEmpty()) firstAt = clock()
        pending += candidate
    }

    /** Flushes the batch when its first candidate is at least [intervalMs] old. True when it sent one. */
    @Synchronized
    fun tick(): Boolean {
        val started = firstAt
        return if (started != null && clock() - started >= intervalMs) flushNow() else false
    }

    /** Sends whatever is queued at once (the call is ending or the batch must not wait). True when it sent one. */
    @Synchronized
    fun flushNow(): Boolean {
        if (pending.isEmpty()) return false
        val batch = pending.toList()
        pending.clear()
        firstAt = null
        flush(batch)
        return true
    }

    /** Drops whatever is queued (the call ended). */
    @Synchronized
    fun clear() {
        pending.clear()
        firstAt = null
    }

    /** The batching interval. */
    companion object {
        /** Candidates are trickled every 100 ms. */
        const val INTERVAL_MS = 100L
    }
}
