package app.msgr.core.live

/**
 * Hand-written fakes for the live-delivery seams (MSGR-3.7-ANDROID). Synchronous: a test drives every socket event and
 * runs every scheduled task itself, so nothing ever sleeps or waits.
 */
class FakeLiveSocketFactory(
    private val log: MutableList<String> = mutableListOf(),
    /** Runs on each open, after the socket exists (e.g. answer every connect with a failure). */
    private val onOpenCall: (FakeLiveSocket) -> Unit = {},
) : LiveSocketFactory {
    /** Every socket opened, in order. */
    val sockets = mutableListOf<FakeLiveSocket>()

    override fun open(listener: LiveSocketListener): LiveSocket {
        val socket = FakeLiveSocket(listener, log)
        sockets += socket
        onOpenCall(socket)
        return socket
    }

    /** The newest socket. */
    val last: FakeLiveSocket get() = sockets.last()
}

/** One fake socket: records what the client sent (into the shared [log] as `sent:<text>`) and how it closed. */
class FakeLiveSocket(
    val listener: LiveSocketListener,
    private val log: MutableList<String>,
) : LiveSocket {
    /** Frames the client sent on this socket. */
    val sent = mutableListOf<String>()

    /** The close code the client sent, if it closed this socket. */
    var closedWith: Int? = null

    override fun send(text: String): Boolean {
        sent += text
        log += "sent:$text"
        return closedWith == null
    }

    override fun close(
        code: Int,
        reason: String,
    ) {
        closedWith = code
    }
}

/** Records every scheduled delay; [runNext] runs the oldest task not yet run or cancelled. */
class FakeScheduler : ReconnectScheduler {
    private class Task(
        val delayMs: Long,
        val run: () -> Unit,
    ) {
        var cancelled = false
        var done = false
    }

    private val tasks = mutableListOf<Task>()

    /** Every delay asked for, in order. */
    val delays: List<Long> get() = tasks.map { it.delayMs }

    /** Tasks neither run nor cancelled. */
    val pending: Int get() = tasks.count { !it.cancelled && !it.done }

    override fun schedule(
        delayMs: Long,
        task: () -> Unit,
    ): Cancellable {
        val entry = Task(delayMs, task)
        tasks += entry
        return Cancellable { entry.cancelled = true }
    }

    /** Runs the oldest pending task; fails when there is none. */
    fun runNext() {
        val next = checkNotNull(tasks.firstOrNull { !it.cancelled && !it.done }) { "no pending task; delays $delays" }
        next.done = true
        next.run()
    }
}
