package app.msgr.core.live

import kotlin.math.roundToLong

/**
 * The WebSocket reconnect delays (MSGR-3.7-ANDROID): 1, 2, 4, 8, ... s up to [MAX_MS], each jittered by at most
 * ±[JITTER] so a fleet of clients dropped by one server restart does not reconnect in lockstep. [random] returns a
 * value in [0, 1] and is injected so tests pin both jitter extremes. Not thread-safe; [WebSocketClient] holds its lock.
 */
class ReconnectBackoff(
    private val random: () -> Double = Math::random,
) {
    private var attempt = 0

    /** The delay before the next reconnect, in ms; each call doubles the base for the call after it. */
    fun next(): Long {
        val base = baseFor(attempt)
        if (attempt < MAX_SHIFT) attempt++
        val factor = 1.0 + (random().coerceIn(0.0, 1.0) * 2 - 1) * JITTER
        return (base * factor).roundToLong().coerceAtMost(MAX_MS)
    }

    /** Back to the 1 s first delay; called after every received frame. */
    fun reset() {
        attempt = 0
    }

    /** Delay policy. */
    companion object {
        /** The first delay. */
        const val BASE_MS = 1_000L

        /** No delay is ever longer than this, jitter included. */
        const val MAX_MS = 60_000L

        /** The largest jitter, as a fraction of the base delay (20 %). */
        const val JITTER = 0.20

        /** 1 s shl 6 = 64 s is already past [MAX_MS]; stop counting there so the shift never overflows. */
        private const val MAX_SHIFT = 6

        private fun baseFor(attempt: Int): Long = minOf(MAX_MS, BASE_MS shl attempt)
    }
}
