package app.msgr.core.live

import app.msgr.core.log.Logger
import app.msgr.core.messaging.AckFrame
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessagingJson
import app.msgr.core.messaging.WireEnvelope
import kotlinx.serialization.SerializationException

/**
 * The live-delivery socket's rules (MSGR-3.7-ANDROID), pure JVM over the [LiveSocketFactory] seam:
 *
 * - each text frame is one envelope, handed to [processor]; `{"ack":"<guid>"}` goes back ONLY after it returned
 *   [EnvelopeOutcome.Ack]. A frame whose processing throws is not acked (the server redelivers it), and the frames
 *   after it are still processed;
 * - a lost connection reconnects after [ReconnectBackoff]'s jittered 1, 2, 4 … 60 s, reset by any received frame;
 * - close code [CLOSE_REPLACED] (another connection of this device replaced this one) schedules nothing: only the
 *   next [start] (the next foreground) connects again;
 * - a 401 upgrade answer calls [onUnauthorized] and never retries, not even on [start];
 * - every successful connect calls [onConnected] (:app refreshes pre-keys there).
 *
 * Thread-safe: socket callbacks arrive on the socket's thread, reconnects on the scheduler's. Events of a socket this
 * client already replaced or stopped are ignored. Logs event names only — never a guid, sender or frame.
 */
// detekt LongParameterList: each collaborator is a separate seam the tests replace; none is optional.
@Suppress("LongParameterList")
class WebSocketClient(
    private val factory: LiveSocketFactory,
    private val processor: (IncomingEnvelope) -> EnvelopeOutcome,
    private val scheduler: ReconnectScheduler,
    private val backoff: ReconnectBackoff,
    private val onConnected: () -> Unit = {},
    private val onUnauthorized: () -> Unit = {},
    private val logger: Logger? = null,
) {
    /** Where the client is; read by tests and by :app's lifecycle. */
    enum class State { Idle, Connecting, Open, Waiting, Replaced, Unauthorized, Stopped }

    private val lock = Any()
    private var generation = 0
    private var socket: LiveSocket? = null
    private var pending: Cancellable? = null

    /** The current state. */
    @Volatile
    var state: State = State.Idle
        private set

    /**
     * Connects unless already open or connecting. Clears [State.Replaced] (the next foreground); does nothing once
     * [State.Unauthorized].
     */
    fun start() {
        val gen =
            synchronized(lock) {
                if (state == State.Unauthorized || state == State.Connecting || state == State.Open) return
                pending?.cancel()
                pending = null
                beginConnect()
            }
        connect(gen)
    }

    /** Closes the socket (code 1000) and calls off any scheduled reconnect; [start] connects again. */
    fun stop() {
        val closing =
            synchronized(lock) {
                pending?.cancel()
                pending = null
                generation++
                if (state != State.Unauthorized) state = State.Stopped
                socket.also { socket = null }
            }
        closing?.close(CLOSE_NORMAL, "background")
    }

    /** Under [lock]: a new generation, so every event of an earlier socket is ignored from now on. */
    private fun beginConnect(): Int {
        state = State.Connecting
        return ++generation
    }

    private fun connect(gen: Int) {
        val opened = factory.open(Listener(gen))
        val keep =
            synchronized(lock) {
                val current = gen == generation && (state == State.Connecting || state == State.Open)
                if (current) socket = opened
                current
            }
        if (!keep) opened.close(CLOSE_NORMAL, "superseded")
    }

    private fun onOpen(gen: Int) {
        synchronized(lock) {
            if (gen != generation) return
            state = State.Open
        }
        logger?.info(TAG, "socket_open")
        onConnected()
    }

    // detekt ReturnCount: stale socket, malformed frame (two parse failures) and a throwing processor each end the
    // frame without an ack; the early returns keep "ack only after Ack" the one path that reaches send().
    @Suppress("ReturnCount")
    private fun onFrame(
        gen: Int,
        text: String,
    ) {
        val target =
            synchronized(lock) {
                if (gen != generation) return
                backoff.reset()
                socket
            }
        val envelope =
            try {
                MessagingJson.decodeFromString<WireEnvelope>(text).toIncoming()
            } catch (_: SerializationException) {
                logger?.warn(TAG, "socket_frame_malformed")
                return
            } catch (_: IllegalArgumentException) {
                logger?.warn(TAG, "socket_frame_malformed")
                return
            }
        val outcome =
            try {
                processor(envelope)
            } catch (
                // detekt TooGenericExceptionCaught: whatever the processor throws (msgr.db, a receipt's network leg),
                // the frame stays unacked so the server redelivers it, and the next frame is still processed.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                logger?.error(TAG, "envelope_process_failed", e)
                return
            }
        when (outcome) {
            is EnvelopeOutcome.Ack -> target?.send(MessagingJson.encodeToString(AckFrame(envelope.guid)))
        }
    }

    private fun onClosed(
        gen: Int,
        code: Int,
    ) {
        synchronized(lock) {
            if (gen != generation) return
            socket = null
            if (code == CLOSE_REPLACED) {
                state = State.Replaced
                logger?.info(TAG, "socket_replaced")
                return
            }
            scheduleReconnect()
        }
    }

    private fun onFailure(
        gen: Int,
        httpStatus: Int?,
    ) {
        synchronized(lock) {
            if (gen != generation) return
            socket = null
            if (httpStatus == HTTP_UNAUTHORIZED) {
                state = State.Unauthorized
                generation++
            } else {
                scheduleReconnect()
                return
            }
        }
        logger?.warn(TAG, "socket_unauthorized")
        onUnauthorized()
    }

    /** Under [lock]: waits out the next backoff delay, then connects (unless stopped or restarted meanwhile). */
    private fun scheduleReconnect() {
        state = State.Waiting
        val gen = generation
        pending =
            scheduler.schedule(backoff.next()) {
                val next =
                    synchronized(lock) {
                        if (gen != generation || state != State.Waiting) return@schedule
                        pending = null
                        beginConnect()
                    }
                connect(next)
            }
    }

    private inner class Listener(
        private val gen: Int,
    ) : LiveSocketListener {
        override fun onOpen() = onOpen(gen)

        override fun onFrame(text: String) = onFrame(gen, text)

        override fun onClosed(code: Int) = onClosed(gen, code)

        override fun onFailure(httpStatus: Int?) = onFailure(gen, httpStatus)
    }

    /** Close codes and statuses the client acts on. */
    companion object {
        /** msgr-server closes an older socket of the same device with this when a newer one connects. */
        const val CLOSE_REPLACED = 4409

        /** A normal close, sent by [stop]. */
        const val CLOSE_NORMAL = 1000

        /** The upgrade answer that means the device credential was refused. */
        const val HTTP_UNAUTHORIZED = 401
        private const val TAG = "msgr.socket"
    }
}
