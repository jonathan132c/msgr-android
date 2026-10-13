package app.msgr.core.live

/**
 * Opens the delivery WebSocket (MSGR-3.7-ANDROID): :app implements it over OkHttp (wss://<host>/v1/websocket with the
 * device's Basic credential on the upgrade), tests over a fake, so [WebSocketClient] stays pure JVM.
 */
fun interface LiveSocketFactory {
    /** Starts connecting and returns at once; every later event arrives on [listener], from any thread. */
    fun open(listener: LiveSocketListener): LiveSocket
}

/** One open-or-opening socket. */
interface LiveSocket {
    /** Queues text frame [text]; false when the socket is already closing or closed. */
    fun send(text: String): Boolean

    /** Starts a graceful close with [code] and [reason]. */
    fun close(
        code: Int,
        reason: String,
    )
}

/** What happens on one socket. */
interface LiveSocketListener {
    /** The upgrade succeeded. */
    fun onOpen()

    /** A text frame arrived. */
    fun onFrame(text: String)

    /** The server (or the client) closed the socket with [code]. */
    fun onClosed(code: Int)

    /**
     * The connect or the open socket failed. [httpStatus] is the upgrade's HTTP status when the server answered one
     * (401 = the credential was refused), null for a network failure.
     */
    fun onFailure(httpStatus: Int?)
}

/** Runs a task later (:app: a coroutine delay; tests: a recorder they advance by hand). */
fun interface ReconnectScheduler {
    /** Runs [task] after [delayMs]; the returned handle cancels it if it has not run. */
    fun schedule(
        delayMs: Long,
        task: () -> Unit,
    ): Cancellable
}

/** A scheduled task that can still be called off. */
fun interface Cancellable {
    /** Stops the task from running; a no-op once it ran. */
    fun cancel()
}
