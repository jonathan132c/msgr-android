package app.msgr.android.messaging

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
 *
 * Cheap when idle (MSGR-11.26-ANDROID): each pass first reads only the earliest expire_at from msgr.db, and builds the
 * messaging runtime — with its network side effects — only when a message is actually due, so a cold start with
 * nothing timed costs one credential read and one MIN() query.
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
            val wait =
                pass(
                    probe = { Messaging.guarded("expiry_open_failed") { earliestExpireAt(context) } ?: Outcome.Stop },
                    expire = {
                        val runtime = Messaging.guarded("expiry_open_failed") { Messaging.get(context) }
                        if (runtime == null) {
                            Outcome.Stop
                        } else {
                            Messaging.guarded("expiry_run_failed") { Outcome.Due(runtime.disappearing.runExpiry()) }
                                ?: Outcome.Failed
                        }
                    },
                    now = System::currentTimeMillis,
                )
            when (wait) {
                Wait.Stop -> return
                Wait.ForWake -> wakeUps.receive()
                is Wait.For -> if (wait.ms > 0) withTimeoutOrNull(wait.ms) { wakeUps.receive() }
            }
        }
    }

    /**
     * The lean probe (MSGR-11.26-ANDROID): the earliest expire_at in msgr.db, read without building the messaging
     * runtime. [Outcome.Stop] while the device has no credential, as [Messaging.get] would end the loop then.
     */
    // detekt InjectDispatcher: the credential read is Keystore IPC plus disk, which belongs on IO, as in Messaging.get.
    @Suppress("InjectDispatcher")
    private suspend fun earliestExpireAt(context: Context): Outcome {
        val app = context.applicationContext
        withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).load() } ?: return Outcome.Stop
        return Outcome.Due(withContext(MsgrDb.dispatcher) { MsgrDb.get(app).messages.earliestExpireAt() })
    }

    /**
     * One pass of the loop, pure so a JVM test pins it: [probe] reads the earliest expire_at; only when that is due at
     * [now] does [expire] run (building the runtime and deleting). Then how long to wait: until the next due time, for
     * a wake alone when nothing expires, [ERROR_RETRY_MS] after a failed run, or stop.
     */
    internal suspend fun pass(
        probe: suspend () -> Outcome,
        expire: suspend () -> Outcome,
        now: () -> Long,
    ): Wait {
        val probed = probe()
        if (probed !is Outcome.Due) return Wait.Stop
        val due = probed.next
        val outcome = if (due != null && due <= now()) expire() else probed
        return when (outcome) {
            Outcome.Stop -> Wait.Stop
            Outcome.Failed -> Wait.For(ERROR_RETRY_MS)
            is Outcome.Due -> outcome.next?.let { Wait.For(it - now()) } ?: Wait.ForWake
        }
    }

    /** What a probe or a run found. */
    internal sealed interface Outcome {
        /** No credential or no runtime: the loop ends until the next start. */
        data object Stop : Outcome

        /** The run failed (logged); it is retried later. */
        data object Failed : Outcome

        /** The earliest expire_at stored after this step, or null when none expires. */
        data class Due(
            val next: Long?,
        ) : Outcome
    }

    /** What the loop does next. */
    internal sealed interface Wait {
        /** End the loop. */
        data object Stop : Wait

        /** Nothing expires: wait for a wake-up alone. */
        data object ForWake : Wait

        /** Wait [ms] (or until a wake-up); 0 or less runs again at once. */
        data class For(
            val ms: Long,
        ) : Wait
    }
}
