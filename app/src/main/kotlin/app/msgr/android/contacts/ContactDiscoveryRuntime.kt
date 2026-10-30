package app.msgr.android.contacts

import android.content.Context
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.android.net.MsgrHttp
import app.msgr.core.discovery.ContactDiscovery
import app.msgr.core.discovery.DefaultDiscoveryClient
import app.msgr.core.discovery.DiscoveredContact
import app.msgr.core.discovery.DiscoveryRunResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Where the current (or last) discovery run stands; holds matches only for the screen, never in a log. */
sealed interface DiscoveryState {
    /** No run yet in this process. */
    data object Idle : DiscoveryState

    /** Running: [done] of [total] lookups sent (0 of 0 while the address book is read). */
    data class Running(
        val done: Int,
        val total: Int,
    ) : DiscoveryState

    /**
     * Finished at [finishedAt] (epoch ms): [matches] are the accounts found; [complete] is false when the rate
     * limit cut it short. Find contacts shows a recent Done again instead of starting a new run. [titles] maps a
     * match's account id to its title as msgr.db recorded it (ContactTitle: name, username, address-book name, then
     * number — MSGR-11.24-ANDROID, MSGR-2.11-ANDROID); a match missing from it is shown by its number.
     */
    data class Done(
        val matches: List<DiscoveredContact>,
        val complete: Boolean,
        val finishedAt: Long = 0L,
        val titles: Map<String, String> = emptyMap(),
    ) : DiscoveryState {
        override fun toString(): String = "Done(${matches.size}, complete=$complete)"
    }

    /** The run failed before any lookup. */
    data object Failed : DiscoveryState
}

/**
 * The process-wide contact-discovery run (MSGR-2.8-ANDROID). It runs on its own process-lifetime scope, not the
 * screen's: paced to the server's two lookups a minute, a large address book takes about a minute, and leaving "Find
 * contacts" must not cancel it. Only the user opening "Find contacts" (with READ_CONTACTS held) starts it — nothing
 * here runs at launch, foreground or on a message. Matches are recorded in msgr.db's contacts table (number and the
 * address-book name joined to it by [ContactNames] kept locally only — only numbers enter discovery), which retitles
 * any existing conversation with that account. A complete run with READ_CONTACTS held also clears the address-book
 * name of every contact it did not match (MSGR-11.62-ANDROID), so an entry deleted from the book stops titling them.
 *
 * The pacing sleeps the run's thread (core's [ContactDiscovery] is pure JVM, so its sleeper is [Thread.sleep]) for up
 * to minutes, so the run has its own thread ([discoveryDispatcher], MSGR-11.24-ANDROID) instead of holding one of the
 * shared Dispatchers.IO threads the database hops, uploads and downloads also need.
 */
object ContactDiscoveryRuntime {
    private const val TAG = "msgr.discovery"

    private val scope = CoroutineScope(SupervisorJob() + discoveryDispatcher())
    private val mutable = MutableStateFlow<DiscoveryState>(DiscoveryState.Idle)
    private var job: Job? = null

    /** The current run's state, for the Find contacts screen. */
    val state: StateFlow<DiscoveryState> = mutable.asStateFlow()

    // One instance, so its pacing window spans runs: a second run right after the first still waits its turn.
    private val discovery by lazy {
        ContactDiscovery(DefaultDiscoveryClient(MsgrHttp), System::currentTimeMillis, Thread::sleep, MsgrLogger)
    }

    /** Starts a run unless one is already running. Call only after the user opened Find contacts with permission. */
    @Synchronized
    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        mutable.value = DiscoveryState.Running(0, 0)
        job = scope.launch { mutable.value = run(app) }
    }

    private suspend fun run(app: Context): DiscoveryState = try {
        // The messaging runtime installs MsgrHttp's device credential; null means there is no credential yet.
        val runtime = Messaging.get(app)
        if (runtime == null) {
            DiscoveryState.Failed
        } else {
            // Checked before reading: without READ_CONTACTS the book reads as empty, which must not clear any name.
            val bookRead = ContactsReader.granted(app)
            val entries = ContactsReader.entries(app)
            val national = ContactsReader.nationalNormalizer(app)
            // Numbers only into discovery (MSGR-2.11-ANDROID): the names stay here, for the local title join below.
            val result =
                discovery.run(entries.map { it.number }, runtime.selfAci, national) { done, total ->
                    mutable.value = DiscoveryState.Running(done, total)
                }
            when (result) {
                is DiscoveryRunResult.Done -> {
                    val records = ContactNames.join(result.contacts, ContactNames.byE164(entries, national))
                    // MSGR-11.62-ANDROID: only a run that saw the whole book clears the names of unmatched contacts.
                    val complete = result.complete && bookRead
                    val titles = runtime.db.profiles.recordDiscoveredAsync(records, complete)
                    DiscoveryState.Done(result.contacts, result.complete, System.currentTimeMillis(), titles)
                }
                is DiscoveryRunResult.Failed -> DiscoveryState.Failed
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (
        // detekt TooGenericExceptionCaught: a provider, SQLCipher or Keystore failure ends the run, never the process.
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        MsgrLogger.error(TAG, "discovery_run_failed", e)
        DiscoveryState.Failed
    }
}

/** The discovery thread's name: what a thread dump (and DiscoveryDispatcherTest) shows for a paced run. */
internal const val DISCOVERY_THREAD = "msgr-discovery"

private const val DISCOVERY_THREAD_IDLE_S = 30L

/**
 * The paced run's own single thread (MSGR-11.24-ANDROID): ContactDiscovery blocks it in Thread.sleep between lookups,
 * which must not starve the shared IO pool. A daemon, so it never keeps the process alive, and it exits after
 * [DISCOVERY_THREAD_IDLE_S] idle seconds, so no thread is held between runs; the next run starts a new one.
 */
internal fun discoveryDispatcher(): CoroutineDispatcher = ThreadPoolExecutor(
    1,
    1,
    DISCOVERY_THREAD_IDLE_S,
    TimeUnit.SECONDS,
    LinkedBlockingQueue(),
) { task -> Thread(task, DISCOVERY_THREAD).apply { isDaemon = true } }
    .apply { allowCoreThreadTimeOut(true) }
    .asCoroutineDispatcher()
