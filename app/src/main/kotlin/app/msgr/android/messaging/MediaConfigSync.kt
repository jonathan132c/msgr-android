package app.msgr.android.messaging

import android.content.Context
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** [HdDefaultCache] over the per-device settings (MSGR-31.7-ANDROID): the last fetched `media.hdDefault`, or absent. */
internal class SettingsHdDefaultCache(
    private val settings: MsgrSettingsStore,
) : HdDefaultCache {
    override fun read(): Boolean? = settings.mediaHdDefault()

    override fun write(value: Boolean) = settings.setMediaHdDefault(value)
}

/**
 * Keeps the review screen's HD default (MSGR-31.7-ANDROID): GET /config (MSGR-31.1-SERVER) on every app foreground —
 * so on launch — while the device has a credential, the answer stored in the per-device settings. A failed fetch
 * changes nothing and is logged as an event, so [hdDefault] answers the last stored value, else off. The rule itself is
 * :core's [HdDefaults]; this object only gives it a transport, a store and a trigger.
 */
object MediaConfigSync {
    private const val TAG = "msgr.config"

    // detekt InjectDispatcher: a process-lifetime background trigger doing blocking HTTP and Keystore work on IO.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Fetches each time the whole app comes to the foreground (ProcessLifecycleOwner). */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { refresh(app) }
            }
        }
    }

    /**
     * One GET /config, stored; nothing when this device has no credential. Never throws (cancellation aside): a failure
     * is logged as an event name and the stored default stays.
     */
    // detekt TooGenericExceptionCaught: Keystore, the settings file and the socket fail in their own ways; none may
    // crash a background trigger, and the next foreground retries.
    @Suppress("TooGenericExceptionCaught")
    suspend fun refresh(context: Context) {
        try {
            val credentials = DeviceCredentialStore.get(context)
            if (credentials.load() == null) return
            // The same supplier registration installs; set here too, since a foreground can precede the UI's.
            MsgrHttp.setAuthHeaderSupplier { credentials.load()?.basicAuthHeader() }
            val cache = SettingsHdDefaultCache(MsgrSettingsStore.load(context))
            HdDefaults(ConfigClient(MsgrHttp, MsgrLogger), cache).refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MsgrLogger.error(TAG, "config_refresh_failed", e)
        }
    }

    /** The stored default (what a review screen starts from): the last fetched value, else off. No request. */
    suspend fun hdDefault(context: Context): Boolean {
        val cached = MsgrSettingsStore.load(context).mediaHdDefault()
        return HdDefaults.resolve(fetched = null, cached = cached)
    }
}
