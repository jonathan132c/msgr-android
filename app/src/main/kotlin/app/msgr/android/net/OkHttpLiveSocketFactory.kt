package app.msgr.android.net

import app.msgr.core.live.LiveSocket
import app.msgr.core.live.LiveSocketFactory
import app.msgr.core.live.LiveSocketListener
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory

/**
 * :core's [LiveSocketFactory] over OkHttp (MSGR-3.7-ANDROID): wss://<host>/v1/websocket on MsgrHttp's one client, with
 * the device's Basic credential on the upgrade. Maps OkHttp's events one to one, delivered on a per-socket event thread
 * rather than OkHttp's reader thread ([Bridge]); a refused upgrade reports its HTTP status (401 = the credential was
 * refused). Never logs a frame.
 */
object OkHttpLiveSocketFactory : LiveSocketFactory {
    private const val NORMAL_CLOSURE = 1000
    private const val EVENT_THREAD = "msgr-live-events"

    override fun open(listener: LiveSocketListener): LiveSocket {
        val socket =
            try {
                MsgrHttp.newWebSocket(Bridge(listener))
            } catch (_: IOException) {
                // No credential right now: report it like a network failure, so the client backs off and retries.
                listener.onFailure(null)
                return Closed
            }
        return object : LiveSocket {
            override fun send(text: String): Boolean = socket.send(text)

            override fun close(
                code: Int,
                reason: String,
            ) {
                socket.close(code, reason)
            }
        }
    }

    /**
     * OkHttp's listener, forwarding each event to :core's on the socket's own single event thread
     * (MSGR-11.20-ANDROID), in arrival order. Never on OkHttp's reader thread: processing a frame can block on a
     * receipt's HTTP call for up to MsgrHttp's 30 s timeout, longer than the 25 s ping interval, and a reader stuck
     * that long misses the pong and fails the socket. Frames queue while one is processed (the server only sends
     * unacked envelopes, and processing is serial either way); after a terminal event (onClosed / onFailure) the
     * executor shuts down once the queue drains, so a reconnect never leaks a thread.
     */
    internal class Bridge(
        private val listener: LiveSocketListener,
        private val events: ExecutorService = newEventExecutor(),
    ) : WebSocketListener() {
        override fun onOpen(
            webSocket: WebSocket,
            response: Response,
        ) = forward { listener.onOpen() }

        override fun onMessage(
            webSocket: WebSocket,
            text: String,
        ) = forward { listener.onFrame(text) }

        override fun onClosing(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) {
            // Answer the server's close at once with a plain 1000 (echoing its code could be a reserved one, such
            // as 1005); onClosed then reports the SERVER's code, e.g. 4409. A protocol reply, not a listener event, so
            // it stays on the reader thread.
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onClosed(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) = terminal { listener.onClosed(code) }

        override fun onFailure(
            webSocket: WebSocket,
            t: Throwable,
            response: Response?,
        ) {
            val status = response?.code
            terminal { listener.onFailure(status) }
        }

        /** Queues the socket's last event, then lets the executor finish what is queued and stop. */
        private fun terminal(event: () -> Unit) {
            forward(event)
            events.shutdown()
        }

        /** Queues [event]; one arriving after the terminal event (the socket is already over) is dropped. */
        private fun forward(event: () -> Unit) {
            try {
                events.execute(event)
            } catch (_: RejectedExecutionException) {
                // The executor already shut down after onClosed/onFailure: nothing is listening for this socket.
            }
        }
    }

    /** Daemon threads: they never keep the process alive, and their name shows up in a thread dump. */
    private val eventThreads = ThreadFactory { task -> Thread(task, EVENT_THREAD).apply { isDaemon = true } }

    /** One event thread per socket. */
    private fun newEventExecutor(): ExecutorService = Executors.newSingleThreadExecutor(eventThreads)

    /** The socket that never opened. */
    private object Closed : LiveSocket {
        override fun send(text: String): Boolean = false

        override fun close(
            code: Int,
            reason: String,
        ) = Unit
    }
}
