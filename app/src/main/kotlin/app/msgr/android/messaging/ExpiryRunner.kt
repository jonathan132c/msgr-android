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
 * Drives :core's ExpiryWorker (MSGR-5.2-ANDROID), shaped exactly like [OutboxRunner]: one coroutine that deletes
 * whatever has expired, then waits until the earliest expire_at still stored — or until [wake] says a send, a
 * mark-read or an arrival read on screen may have started an earlier countdown. It never polls: with nothing timed,
 * it waits for a wake-up alone.
 *
 * Started on every process start (MsgrApp), every app foreground and whenever the messaging runtime is (re)built, so
 * it runs while the process lives; does nothing (and ends) while the device has no credential. A delete that comes
 * late because the process was dead happens on the next start.
 */
object ExpiryRunner {
    /** After an unexpected failure (msgr.db, Keystore), the runner tries again this much later. */
    private const val ERROR_RETRY_MS = 30_000L

    // detekt InjectDispatcher: a process-lifetime background loop; its store work is moved to IO by Messaging.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wakeUps = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    /** Starts the runner each time the whole app comes to the foreground (ProcessLifecycleOwner). */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = start(app)
        }
    }

    /** Runs the loop when it is not running, and wakes it so it re-reads the earliest expire_at. */
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (job?.isActive != true) job = scope.launch { loop(app) }
        }
        wake()
    }

    /** A countdown may have started or moved earlier: a running loop re-reads the earliest expire_at at once. */
    fun wake() {
        wakeUps.trySend(Unit)
    }

    private suspend fun loop(context: Context) {
        while (true) {
            val runtime = Messaging.guarded("expiry_open_failed") { Messaging.get(context) } ?: return
            // Due(null) = nothing expires; a null Due = the run failed (logged) and is retried later.
            val due = Messaging.guarded("expiry_run_failed") { Due(runtime.disappearing.runExpiry()) }
            val wait =
                when {
                    due == null -> ERROR_RETRY_MS
                    due.next == null -> null
                    else -> due.next - System.currentTimeMillis()
                }
            when {
                wait == null -> wakeUps.receive()
                wait > 0 -> withTimeoutOrNull(wait) { wakeUps.receive() }
            }
        }
    }

    /** One run's answer: when the next message expires, or null when none does. */
    private class Due(
        val next: Long?,
    )
}
