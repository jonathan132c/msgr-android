package app.msgr.android.messaging

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.device.CredentialState
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.keys.PreKeySync
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.android.net.OkHttpLiveSocketFactory
import app.msgr.android.notify.MessageNotifier
import app.msgr.core.live.Cancellable
import app.msgr.core.live.DrainResult
import app.msgr.core.live.MailboxFetcher
import app.msgr.core.live.ReconnectBackoff
import app.msgr.core.live.ReconnectScheduler
import app.msgr.core.live.WebSocketClient
import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.IncomingEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Live delivery's lifecycle in :app (MSGR-3.7-ANDROID), around :core's [WebSocketClient] and [MailboxFetcher]:
 *
 * - on every process foreground: drain the mailbox (GET /messages), THEN connect the socket;
 * - on background: keep the socket for [GRACE_MS], then close it (a foreground within the grace cancels the close);
 * - every successful connect refreshes pre-keys (PreKeySync.sync, in its own coroutine — never under the protocol
 *   lock, which is not reentrant);
 * - a 401 upgrade marks the credential invalid and tells the UI ([CredentialState]), which shows the re-register
 *   screen; with the credential invalid, Messaging.get returns null, so nothing connects again;
 * - an FCM wake calls [drain] under its 9 s deadline.
 *
 * Every envelope goes through MessagingRuntime.processEnvelope (guid check + decrypt + record under the protocol
 * lock), bridged with runBlocking on the socket's event thread or an IO thread — never on OkHttp's reader thread
 * (OkHttpLiveSocketFactory hands frames off it, so a slow receipt cannot cost the socket its pong) and never on
 * MsgrDb.dispatcher. Does nothing while the device has no valid credential. Logs event names only.
 */
object LiveDelivery {
    private const val TAG = "msgr.live"

    /** How long the socket stays open after the app leaves the foreground. */
    const val GRACE_MS = 30_000L

    // detekt InjectDispatcher: a process-lifetime background scope, like OutboxRunner's and PreKeySync's.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connecting = Mutex()
    private var closeJob: Job? = null
    private var client: WebSocketClient? = null
    private var clientRuntime: MessagingRuntime? = null

    /** True while the whole app is in the foreground: notifications are posted only when it is not. */
    @Volatile
    var foreground: Boolean = false
        private set

    private val scheduler =
        ReconnectScheduler { delayMs, task ->
            val job =
                scope.launch {
                    delay(delayMs)
                    task()
                }
            Cancellable { job.cancel() }
        }

    /** Drains then connects on each app foreground, and closes the socket [GRACE_MS] after each background. */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground = true
                synchronized(this@LiveDelivery) { closeJob?.cancel() }
                scope.launch { connect(app) }
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground = false
                val job =
                    scope.launch {
                        delay(GRACE_MS)
                        currentClient()?.stop()
                    }
                synchronized(this@LiveDelivery) {
                    closeJob?.cancel()
                    closeJob = job
                }
            }
        }
    }

    /**
     * Drains the mailbox once (an FCM wake passes its deadline; null = none). Returns null when there is no runtime
     * (no valid credential) or the drain failed unexpectedly (logged). Never throws but cancellation.
     */
    suspend fun drain(
        context: Context,
        deadlineMs: Long?,
    ): DrainResult? {
        val app = context.applicationContext
        val runtime = Messaging.guarded("live_open_failed") { Messaging.get(app) } ?: return null
        return drainWith(app, runtime, deadlineMs)
    }

    /**
     * Foreground: the pull path first (so nothing waits for the socket), then the socket — unless the app left the
     * foreground during the drain. [force] (the test hook only) connects regardless of that check.
     */
    private suspend fun connect(
        app: Context,
        force: Boolean = false,
    ) {
        connecting.withLock {
            val runtime = Messaging.guarded("live_open_failed") { Messaging.get(app) } ?: return
            // MSGR-33.13-ANDROID: a groupDisband an earlier connect could not confirm is confirmed again now.
            Messaging.guarded("group_disband_retry_failed") { runtime.groups.retryDisbandChecks() }
            ConversationDisbands.sync(app, runtime)
            drainWith(app, runtime, deadlineMs = null)
            if (!force && !foreground) return
            Messaging.guarded("socket_start_failed") { clientFor(app, runtime).start() }
        }
    }

    // detekt InjectDispatcher: the pull path is blocking HTTP plus protocol work, which belongs on IO.
    @Suppress("InjectDispatcher")
    private suspend fun drainWith(
        app: Context,
        runtime: MessagingRuntime,
        deadlineMs: Long?,
    ): DrainResult? = Messaging.guarded("mailbox_drain_failed") {
        withContext(Dispatchers.IO) {
            MailboxFetcher(MsgrHttp, bridge(app, runtime), System::currentTimeMillis, MsgrLogger).drain(deadlineMs)
        }
    }

    /**
     * The blocking processor :core calls, from the socket's event thread or an IO thread (never OkHttp's reader
     * thread): decrypt-once under the protocol lock, then (best effort, never blocking the ack) the notification.
     */
    private fun bridge(
        app: Context,
        runtime: MessagingRuntime,
    ): (IncomingEnvelope) -> EnvelopeOutcome = { envelope ->
        runBlocking {
            runtime.processEnvelope(envelope).also { outcome ->
                Messaging.guarded("notify_failed") { MessageNotifier.onOutcome(app, runtime, outcome, foreground) }
            }
        }
    }

    private fun clientFor(
        app: Context,
        runtime: MessagingRuntime,
    ): WebSocketClient = synchronized(this) {
        client?.takeIf { clientRuntime === runtime }
            ?: WebSocketClient(
                factory = OkHttpLiveSocketFactory,
                processor = bridge(app, runtime),
                scheduler = scheduler,
                backoff = ReconnectBackoff(),
                onConnected = {
                    scope.launch {
                        ConversationDisbands.sync(app, runtime)
                        PreKeySync.sync(app)
                    }
                },
                onUnauthorized = { scope.launch { onUnauthorized(app) } },
                logger = MsgrLogger,
            ).also {
                client?.stop()
                client = it
                clientRuntime = runtime
            }
    }

    private fun currentClient(): WebSocketClient? = synchronized(this) { client }

    /** The server refused the credential: record it durably, drop the client, and send the UI to re-register. */
    private fun onUnauthorized(app: Context) {
        try {
            DeviceCredentialStore.get(app).markInvalid()
        } catch (
            // detekt TooGenericExceptionCaught: a Keystore/prefs failure must not keep the UI from leaving the shell.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            MsgrLogger.error(TAG, "credential_invalidate_failed", e)
        }
        synchronized(this) {
            client = null
            clientRuntime = null
        }
        CredentialState.invalidate()
    }

    /**
     * Test-only: drains, then connects the socket now, as a foreground would. Connects even if a process ON_STOP lands
     * during the drain (ProcessLifecycleOwner dispatches it 700 ms after the previous test's activity paused), so the
     * socket under test never depends on that timing.
     */
    @VisibleForTesting
    suspend fun connectForTest(context: Context) {
        foreground = true
        connect(context.applicationContext, force = true)
    }

    /** Test-only: closes and forgets the socket and leaves the foreground state. */
    @VisibleForTesting
    fun resetForTest() {
        foreground = false
        synchronized(this) {
            closeJob?.cancel()
            client?.stop()
            client = null
            clientRuntime = null
        }
    }
}
