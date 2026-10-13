package app.msgr.android.messaging

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Drives :core's Outbox (MSGR-3.6-ANDROID): one coroutine that sends whatever is due, then waits until the next
 * attempt is due — or until [start] wakes it because a message was just queued or retried. It never polls: the
 * wait is the outbox's own next-due time, and an empty outbox waits for a wake-up alone.
 *
 * Started on every app foreground and on every send; does nothing (and ends) while the device has no credential.
 */
object OutboxRunner {
    /** After an unexpected failure (msgr.db, Keystore), the runner tries again this much later. */
    private const val ERROR_RETRY_MS = 30_000L

    // detekt InjectDispatcher: a process-lifetime background loop; its protocol work is moved to IO by Messaging.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    /** Starts the runner each time the whole app comes to the foreground (ProcessLifecycleOwner). */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = start(app)
        }
    }

    /** Runs the loop when it is not running, and wakes it so it waits for a just-queued message's due time. */
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (job?.isActive != true) job = scope.launch { loop(app) }
        }
        wake.trySend(Unit)
    }

    private suspend fun loop(context: Context) {
        while (true) {
            val runtime = Messaging.guarded("outbox_open_failed") { Messaging.get(context) } ?: return
            // Due(null) = the outbox is empty; a null Due = the run failed (logged) and is retried later.
            val due = Messaging.guarded("outbox_run_failed") { Due(runtime.runDue()) }
            val wait =
                when {
                    due == null -> ERROR_RETRY_MS
                    due.next == null -> null
                    else -> due.next - System.currentTimeMillis()
                }
            when {
                wait == null -> wake.receive()
                wait > 0 -> withTimeoutOrNull(wait) { wake.receive() }
            }
        }
    }

    /** One run's answer: when the next attempt is due, or null when nothing is queued. */
    private class Due(
        val next: Long?,
    )
}
