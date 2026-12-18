package app.msgr.android.messaging

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.core.config.ConfigClient
import app.msgr.core.config.HdDefaultCache
import app.msgr.core.config.HdDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [HdDefaultCache] over the per-device settings (MSGR-31.7-ANDROID): the last fetched `media.hdDefault`, or absent. */
internal class SettingsHdDefaultCache(
    private val settings: MsgrSettingsStore,
) : HdDefaultCache {
    /** Whether a fetched default was stored through this cache: HdDefaults writes only a good reply. */
    var wrote = false
        private set

    override fun read(): Boolean? = settings.mediaHdDefault()

    override fun write(value: Boolean) {
        settings.setMediaHdDefault(value)
        wrote = true
    }
}

/**
 * The foreground trigger's single flight and freshness window (MSGR-31.7-ANDROID review): [tryStart] admits a
 * refresh only when none is running and no fetched one finished within [freshMs] of [now]; [finish] ends the flight
 * and opens that window only when its `fetched` says the config was stored, so a foreground with no credential or a
 * failed request never holds back the next one. Pure over its clock, so it unit-tests on the JVM.
 */
internal class ConfigRefreshGate(
    private val freshMs: Long,
    private val now: () -> Long,
) {
    private var running = false
    private var finishedAt: Long? = null

    @Synchronized
    fun tryStart(): Boolean {
        val last = finishedAt
        if (running || (last != null && now() - last < freshMs)) return false
        running = true
        return true
    }

    @Synchronized
    fun finish(fetched: Boolean) {
        running = false
        if (fetched) finishedAt = now()
    }
}

/**
 * Keeps the review screen's HD default (MSGR-31.7-ANDROID): GET /config (MSGR-31.1-SERVER) on app foreground — so
 * on launch; one at a time, not again within [FRESH_MS] of a stored answer — while the device has a credential, the
 * answer stored in the per-device settings. A failed fetch changes nothing and is logged as an event, so [hdDefault]
 * answers the last stored value, else off. The rule itself is :core's [HdDefaults]; this object only gives it a
 * transport, a store and a trigger.
 */
object MediaConfigSync {
    private const val TAG = "msgr.config"

    // detekt InjectDispatcher: a process-lifetime background trigger doing blocking HTTP and Keystore work on IO.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** How long a finished foreground refresh stands before the next foreground fetches again. */
    const val FRESH_MS = 60_000L

    private val gate = ConfigRefreshGate(FRESH_MS) { SystemClock.elapsedRealtime() }

    /**
     * Fetches when the whole app comes to the foreground (ProcessLifecycleOwner) — at most one at a time, and not again
     * within [FRESH_MS] of the last stored answer, so quick foreground/background flips cannot stack requests.
     */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (!gate.tryStart()) return
                scope.launch {
                    var fetched = false
                    try {
                        fetched = refresh(app)
                    } finally {
                        gate.finish(fetched)
                    }
                }
            }
        }
    }

    /**
     * One GET /config, stored; nothing when this device has no credential. Never throws (cancellation aside): a failure
     * is logged as an event name and the stored default stays. True only when a fetched default was stored.
     */
    // detekt TooGenericExceptionCaught: Keystore, the settings file and the socket fail in their own ways; none may
    // crash a background trigger, and the next foreground retries.
    @Suppress("TooGenericExceptionCaught")
    suspend fun refresh(context: Context): Boolean = try {
        val credentials = DeviceCredentialStore.get(context)
        if (credentials.load() == null) {
            false
        } else {
            // The same supplier registration installs; set here too, since a foreground can precede the UI's.
            MsgrHttp.setAuthHeaderSupplier { credentials.load()?.basicAuthHeader() }
            val cache = SettingsHdDefaultCache(MsgrSettingsStore.load(context))
            HdDefaults(ConfigClient(MsgrHttp, MsgrLogger), cache).refresh()
            cache.wrote
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MsgrLogger.error(TAG, "config_refresh_failed", e)
        false
    }

    /**
     * The stored default (what a review screen starts from): the last fetched value, else off. No request. The
     * settings file is opened and read on IO (Keystore IPC and decryption), never on the caller's thread: SeedHdDefault
     * calls this from a Main-dispatched LaunchedEffect (MSGR-11.254-ANDROID).
     */
    suspend fun hdDefault(context: Context): Boolean = hdDefault { MsgrSettingsStore.get(context) }

    /** [hdDefault] over a store source, with the dispatcher the read runs on named so a test can observe it. */
    internal suspend fun hdDefault(
        io: CoroutineDispatcher = Dispatchers.IO,
        store: () -> MsgrSettingsStore,
    ): Boolean = withContext(io) { HdDefaults.resolve(fetched = null, cached = store().mediaHdDefault()) }
}
